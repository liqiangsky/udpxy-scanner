/**
 * UDPXY Scanner 上报中转 Cloudflare Worker。
 *
 * 职责边界：
 * - App 只把聚合好的「全量文件快照」通过一次 POST 发来（分组 JSON + data/index.json）；
 * - GitHub 仓库、Token 只保存在 Worker 的机密环境变量里，绝不下发到 App；
 * - 由 Worker 在 GitHub 上完成：取基线树 → 建 blob → 构建新树（含删除本次已不存在的旧分组）
 *   → 建提交 → 更新分支引用。
 *
 * 环境变量（机密用 `wrangler secret put`，不要写进 wrangler.toml 或提交）：
 *   REPORT_SECRET   App 请求头 X-Api-Key 的共享密钥，两边必须一致
 *   GITHUB_TOKEN    GitHub 细粒度 Token，目标仓库 Contents 读写权限
 *   GITHUB_REPO     目标仓库，格式 owner/repo
 *   GITHUB_BRANCH   目标分支，默认 main（普通变量，可在 wrangler.toml 的 [vars] 配置）
 *
 * 请求契约（App → Worker）：
 *   POST <worker-url>
 *   Header: Content-Type: application/json
 *           X-Api-Key: <REPORT_SECRET>
 *   Body: { "exportedAt": <unix 秒>, "files": [ { "path": "data/<slug>.json", "body": "<JSON 文本>" }, ... ] }
 *
 * 响应契约（Worker → App）：
 *   200 { "ok": true,  "message": "...", "commit": "<commit sha>" }
 *   非 2xx 或 ok=false 视为上报失败，message 为可读原因。
 */

const API_ROOT = "https://api.github.com";

/** 只允许写 data/ 下的 .json，拒绝路径穿越与非法字符。 */
function pathGuard(p) {
  if (typeof p !== "string" || p.length === 0 || p.length > 300) return false;
  if (!p.startsWith("data/")) return false;
  if (p.endsWith("/")) return false;
  if (!p.endsWith(".json")) return false;
  if (p.includes("..") || p.includes("\\") || p.includes("\0") || p.includes("//")) return false;
  return true;
}

/** UTF-8 字符串 → base64（分块避免大文件栈溢出）。 */
function base64Encode(str) {
  const bytes = new TextEncoder().encode(str);
  let bin = "";
  const chunk = 0x8000;
  for (let i = 0; i < bytes.length; i += chunk) {
    bin += String.fromCharCode.apply(null, bytes.subarray(i, i + chunk));
  }
  return btoa(bin);
}

function jsonResponse(obj, status = 200) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8" },
  });
}

/** 调 GitHub Git Data API，返回解析后的 JSON；非 2xx 抛出带状态码的错误。 */
async function gh(method, path, token, body) {
  const headers = {
    Authorization: `Bearer ${token}`,
    Accept: "application/vnd.github+json",
    "User-Agent": "udpxy-scanner-worker",
    "X-GitHub-Api-Version": "2022-11-28",
  };
  const init = { method, headers };
  if (body !== undefined) {
    init.body = JSON.stringify(body);
    headers["Content-Type"] = "application/json";
  }
  const resp = await fetch(`${API_ROOT}${path}`, init);
  let data = null;
  const text = await resp.text();
  if (text) {
    try { data = JSON.parse(text); } catch { data = { raw: text }; }
  }
  if (!resp.ok) {
    const reason = data && (data.message || (Array.isArray(data.errors) && data.errors.map((e) => e.message).join("; "))) || resp.statusText;
    const err = new Error(`GitHub ${resp.status}: ${reason}`);
    err.status = resp.status;
    throw err;
  }
  return data;
}

/** 把本次全量文件快照提交到目标分支，返回提交 sha 与汇总消息。 */
async function commitSnapshot(env, files, exportedAt) {
  const token = env.GITHUB_TOKEN;
  const repo = (env.GITHUB_REPO || "").trim();
  const branch = (env.GITHUB_BRANCH || "main").trim();
  if (!token || !repo || !repo.includes("/")) {
    const err = new Error("Worker 未配置 GITHUB_TOKEN 或 GITHUB_REPO");
    err.status = 500;
    throw err;
  }
  const [owner, name] = repo.split("/");
  const repoPath = `/repos/${owner}/${name}`;

  // 1) 取分支最新 commit 与其基线树
  const ref = await gh("GET", `${repoPath}/git/refs/heads/${branch}`, token);
  const headSha = ref.object && ref.object.sha;
  if (!headSha) throw new Error("未取到分支 HEAD");
  const headCommit = await gh("GET", `${repoPath}/git/commits/${headSha}`, token);
  const baseTreeSha = headCommit.tree && headCommit.tree.sha;

  // 2) 列基线 data/ 下现有分组文件，用于删除「本次快照里已不存在」的旧分组
  let baselinePaths = new Set();
  if (baseTreeSha) {
    const baseTree = await gh("GET", `${repoPath}/git/trees/${baseTreeSha}?recursive=1`, token);
    if (baseTree.truncated) {
      console.warn("基线树过大被截断，旧分组删除可能不完整");
    }
    baselinePaths = new Set(
      (baseTree.tree || [])
        .filter((e) => e.type === "blob" && e.path.startsWith("data/") && e.path.endsWith(".json"))
        .map((e) => e.path)
    );
  }

  // 3) 本次文件逐个建 blob，挂到新树
  const entries = [];
  const newPaths = new Set();
  for (const f of files) {
    const blob = await gh("POST", `${repoPath}/git/blobs`, token, {
      content: base64Encode(f.body),
      encoding: "base64",
    });
    entries.push({ path: f.path, mode: "100644", type: "blob", sha: blob.sha });
    newPaths.add(f.path);
  }

  // 4) 删除旧分组：基线有、本次没有的 data/*.json。
  //    关键：删除条目也必须带 mode 与 type，否则 GitHub 报 422 “Must supply a valid tree.mode”。
  let removed = 0;
  for (const p of baselinePaths) {
    if (!newPaths.has(p)) {
      entries.push({ path: p, mode: "100644", type: "blob", sha: null });
      removed++;
    }
  }

  // 5) 基于基线树构建新树
  const newTree = await gh("POST", `${repoPath}/git/trees`, token, {
    base_tree: baseTreeSha,
    tree: entries,
  });

  // 6) 建提交并更新分支引用
  const message = `data: update snapshot at ${exportedAt || Math.floor(Date.now() / 1000)}`;
  const commit = await gh("POST", `${repoPath}/git/commits`, token, {
    message,
    tree: newTree.sha,
    parents: [headSha],
  });
  await gh("PATCH", `${repoPath}/git/refs/heads/${branch}`, token, { sha: commit.sha, force: false });

  return {
    sha: commit.sha,
    message: `已更新 ${files.length} 个文件${removed > 0 ? `，删除 ${removed} 个旧分组` : ""}`,
  };
}

export default {
  async fetch(request, env) {
    // 简单 CORS：App 是原生请求不依赖浏览器预检，这里给浏览器调试留口子。
    if (request.method === "OPTIONS") {
      return new Response(null, {
        status: 204,
        headers: {
          "Access-Control-Allow-Origin": "*",
          "Access-Control-Allow-Methods": "POST, OPTIONS",
          "Access-Control-Allow-Headers": "Content-Type, X-Api-Key",
        },
      });
    }

    if (request.method !== "POST") {
      return jsonResponse({ ok: false, message: "仅支持 POST" }, 405);
    }

    const key = request.headers.get("X-Api-Key") || "";
    if (!env.REPORT_SECRET || key.length === 0 || key !== env.REPORT_SECRET) {
      return jsonResponse({ ok: false, message: "未授权" }, 401);
    }

    let body;
    try {
      body = await request.json();
    } catch {
      return jsonResponse({ ok: false, message: "请求体不是合法 JSON" }, 400);
    }
    const files = Array.isArray(body && body.files) ? body.files : [];
    if (files.length === 0) {
      return jsonResponse({ ok: false, message: "files 为空，没有可提交的内容" }, 400);
    }
    for (const f of files) {
      if (!pathGuard(f.path) || typeof f.body !== "string") {
        return jsonResponse({ ok: false, message: `非法文件路径或内容：${f && f.path}` }, 400);
      }
    }

    try {
      const result = await commitSnapshot(env, files, body.exportedAt);
      return jsonResponse({ ok: true, message: result.message, commit: result.sha });
    } catch (e) {
      console.error("上报提交失败：", e && e.message);
      return jsonResponse({ ok: false, message: (e && e.message) || "Worker 内部错误" }, e.status || 500);
    }
  },
};
