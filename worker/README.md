# 上报中转 Worker（Cloudflare Workers）

Android App 不直接连 GitHub：App 只把聚合好的全量文件快照一次 POST 到本 Worker，由 Worker 再调 GitHub Git Data API 完成建 blob、建树、建提交、推分支。GitHub Token 只保存在 Worker 机密里，不下发到手机。

## 目录

```
worker/
├── src/index.js      # Worker 主逻辑（原生 fetch，无 npm 依赖）
├── wrangler.toml     # Worker 配置（分支等普通变量；机密走 secret）
└── README.md
```

## 前置条件

1. 一个 Cloudflare 账号（免费套餐即可）。
2. 本机装了 Node.js 18+，并安装 Wrangler：
   ```bash
   npm install -g wrangler
   ```
3. 一个 GitHub 细粒度 Token（Fine-grained PAT）：
   - Repository access：Only select repositories → 选本仓库；
   - Permissions → Contents：**Read and write**；Metadata 保持只读；
   - 过期时间按需要设置，Token 只填到 Worker，不要填进 App。

## 部署步骤

在本 `worker/` 目录下依次执行：

1. 登录 Cloudflare（会打开浏览器授权）：
   ```bash
   wrangler login
   ```

2. 配置机密（每条会提示输入值，输入后不会回显）：
   ```bash
   wrangler secret put REPORT_SECRET
   wrangler secret put GITHUB_TOKEN
   wrangler secret put GITHUB_REPO
   ```
   - `REPORT_SECRET`：自定义一串随机密钥，等下 App 上报页的「接口密钥」要填同一串；
   - `GITHUB_TOKEN`：上一步的 GitHub 细粒度 Token；
   - `GITHUB_REPO`：仓库全名，如 `liqiangsky/udpxy-scanner`。
   - 目标分支默认 `main`，如需改分支，编辑 `wrangler.toml` 里的 `GITHUB_BRANCH`。

3. 发布：
   ```bash
   wrangler deploy
   ```
   发布成功后控制台会给出 Worker 地址，形如：
   `https://udpxy-report-worker.<你的子域>.workers.dev`

4. 填到 App：打开 App「设置 → 上报配置」，
   - 上报接口地址：第 3 步的 Worker 地址；
   - 接口密钥：第 2 步的 `REPORT_SECRET`；
   - 保存后点「立即上报」验证；后台流水线跑到「上报」阶段也会走这个地址。

## 请求 / 响应契约

**请求**

```
POST https://<worker>.workers.dev
Content-Type: application/json
X-Api-Key: <REPORT_SECRET>

{
  "exportedAt": 1796998082,
  "files": [
    { "path": "data/index.json", "body": "{...索引 JSON 文本...}" },
    { "path": "data/shanxi-telecom.json", "body": "{...分组 JSON 文本...}" }
  ]
}
```

- `path` 只允许 `data/` 下的 `.json`，拒绝路径穿越；
- `body` 是已经序列化好的 JSON 文本，Worker 不再解析、不改字段，直接当文件内容入库。

**响应**

```json
{ "ok": true, "message": "已更新 N 个文件，删除 M 个旧分组", "commit": "<commit sha>" }
```

失败时 HTTP 非 2xx，Body：

```json
{ "ok": false, "message": "GitHub 422: ..." }
```

App 把非 2xx 或 `ok=false` 都记为上报失败，不回滚已入库的扫描数据。

## 提交逻辑说明

- 收到的是**全量快照**：本次 App 里有哪些分组，就传哪些文件；
- Worker 先取目标分支基线树，列出基线 `data/*.json`；
- 本次快照里没有的旧分组，Worker 会在新树里发一条 `sha: null` 的删除条目（删除条目同样带 `mode: "100644"`、`type: "blob"`，避免 GitHub 422 `Must supply a valid tree.mode`）；
- 新树基于基线树构建，再建一个指向基线 HEAD 的提交，最后 PATCH 分支引用；
- 没有并发合并处理：单设备、单次串行上报，流水线有防重入，一般不会两个提交同时推同一分支。

## 本地调试（可选）

```bash
wrangler dev
```

然后用 curl 模拟 App 请求：

```bash
curl -X POST http://localhost:8787 \
  -H "Content-Type: application/json" \
  -H "X-Api-Key: <REPORT_SECRET>" \
  -d '{"exportedAt": 1796998082, "files": [{"path": "data/index.json", "body": "{\"totalGroups\":0}"}]}'
```

## 安全注意

- `GITHUB_TOKEN`、`GITHUB_REPO`、`REPORT_SECRET` 都是机密，只通过 `wrangler secret put` 配置，不要提交进 git；
- `wrangler.toml` 里只放了非机密的 `GITHUB_BRANCH`；
- App 被拆包也拿不到 GitHub Token，只能拿 Worker 地址和共享密钥；若密钥泄露，在 Cloudflare 控制台轮换 `REPORT_SECRET` 即可。
