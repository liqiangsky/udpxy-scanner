// 从 backup.sql（本机 PostgreSQL 备份）抽取 parameter/config/subscription/host/cache，
// 生成 Android App 内置的 assets/local_seed.json。
// 用法：bun android/tools/gen-seed.ts
import { readFileSync, writeFileSync, mkdirSync } from "node:fs";
import { dirname } from "node:path";

const root = new URL("../../", import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, "$1");
const sqlPath = `${root}backup.sql`;
const outPath = `${root}android/app/src/main/assets/local_seed.json`;

type Row = Record<string, string>;

function unescapeCopy(v: string): string | null {
  if (v === "\\N") return null;
  return v.replace(/\\(.)/g, (_, c: string) => {
    if (c === "t") return "\t";
    if (c === "n") return "\n";
    if (c === "r") return "\r";
    return c;
  });
}

const lines = readFileSync(sqlPath, "utf8").split(/\r?\n/);
const tables: Record<string, Row[]> = {};
let current: { table: string; cols: string[] } | null = null;

for (const line of lines) {
  if (current) {
    if (line === "\\.") {
      current = null;
      continue;
    }
    if (line === "") continue;
    const parts = line.split("\t");
    const row: Row = {};
    current.cols.forEach((c, i) => {
      const v = unescapeCopy(parts[i] ?? "");
      row[c] = v ?? "";
    });
    tables[current.table].push(row);
    continue;
  }
  const m = line.match(/^COPY public\.(\w+) \(([^)]+)\) FROM stdin;$/);
  if (m) {
    const table = m[1];
    const cols = m[2].split(",").map((s) => s.trim());
    tables[table] = [];
    current = { table, cols };
  }
}

const num = (v: string | undefined, def = 0) => {
  const n = Number(v);
  return Number.isFinite(n) ? n : def;
};

const parameters: Record<string, string> = {};
for (const r of tables.parameter ?? []) parameters[r.key] = r.value;

const configs = (tables.config ?? []).map((r) => ({
  name: r.name,
  dataSource: r.data_source,
  region: r.template_region,
  operator: r.template_operator,
  targetName: r.template_target_name,
  targetAddress: r.template_target_address,
  enabled: num(r.enabled, 1) === 1,
}));

const subscriptions = (tables.subscription ?? []).map((r) => ({
  name: r.name,
  uid: r.uid,
  url: r.url,
  type: r.type || "api",
  enabled: num(r.enabled, 1) === 1,
  fetchCron: r.fetch_cron || "",
}));

const hosts = (tables.host ?? []).map((r) => ({
  host: r.host,
  ip: r.ip,
  port: num(r.port),
  uid: r.uid,
  region: r.region,
  operator: r.operator,
  delay: num(r.delay),
  protocol: r.protocol || "udp",
  target: r.target,
  channelName: r.channel_name,
  createdAt: num(r.created_at),
  updatedAt: num(r.updated_at),
}));

const cache = (tables.cache ?? []).map((r) => ({
  uid: r.uid,
  host: r.host,
  active: num(r.active) === 1,
  status: num(r.status),
  createdAt: num(r.created_at),
}));

const seed = { version: 1, parameters, configs, subscriptions, hosts, cache };
mkdirSync(dirname(outPath), { recursive: true });
writeFileSync(outPath, JSON.stringify(seed));
console.log(
  `seed -> ${outPath}\n` +
    `参数 ${Object.keys(parameters).length}，配置 ${configs.length}，订阅 ${subscriptions.length}，` +
    `主机 ${hosts.length}，缓存 ${cache.length}`
);
