// Compiles only the public site. No network requests, upload or private server credentials.
import { readFileSync, mkdirSync, writeFileSync } from "node:fs";
import { createHash } from "node:crypto";
import { resolve, dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { parseArgs } from "node:util";
import { settings } from "./account-deletion/service.mjs";

const here = dirname(fileURLToPath(import.meta.url));
const source = (file) => readFileSync(join(here, file));
const fields = JSON.parse(source("publication.example.json"));
const hostName = /^(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}$/i;
const reserved = /(?:^|\.)(?:localhost|invalid|local|internal|test|example|example\.(?:com|net|org))$/i;
const publicHost = (name) => hostName.test(name) && !reserved.test(name);

function validBase(url) {
  try {
    const site = new URL(url);
    return site.protocol === "https:" && publicHost(site.hostname) && !site.port &&
      (url === site.origin || url === site.origin + site.pathname) &&
      /^(?:\/[a-zA-Z0-9_-]+)*\/?$/.test(site.pathname);
  } catch {
    return false;
  }
}

function validDate(value) {
  const date = new Date(value);
  return /^\d{4}-\d{2}-\d{2}$/.test(value) && Number.isFinite(date.valueOf()) &&
    date.toISOString().slice(0, 10) === value;
}

function validEmail(value) {
  const [local, host, ...rest] = value.split("@");
  return rest.length === 0 && publicHost(host) &&
    /^[a-z0-9_+-]+(?:\.[a-z0-9_+-]+)*$/i.test(local);
}

function validate(input) {
  if (!input || typeof input !== "object" || Array.isArray(input) ||
      Object.keys(input).some((key) => !Object.hasOwn(fields, key))) {
    throw new Error("publication.example.json의 항목만 사용할 수 있습니다.");
  }
  const invalid = new Set();
  for (const key of Object.keys(fields)) {
    const value = input[key];
    if (key === "reviewed") {
      if (value !== true) invalid.add(key);
      continue;
    }
    if (typeof value !== "string" || !value.trim() || value !== value.trim() ||
        /(?:미정|미확정|확인 전|검토 중|추후 결정|\b(?:tbd|todo|placeholder)\b|sb_secret_|service_role|-----BEGIN |[\u0000-\u0009\u000b-\u001f\u007f\u202a-\u202e\u2066-\u2069])/i.test(value)) {
      invalid.add(key);
    }
  }
  if (!invalid.has("email") && !validEmail(input.email)) invalid.add("email");
  if (!invalid.has("effectiveDate") && !validDate(input.effectiveDate)) invalid.add("effectiveDate");
  if (!invalid.has("baseUrl") && !validBase(input.baseUrl)) invalid.add("baseUrl");
  if (!invalid.has("baseUrl")) {
    const options = settings(input, new URL(input.baseUrl).origin);
    if (!options || options.local || !publicHost(new URL(input.url).hostname)) {
      invalid.add("url");
      invalid.add("publishableKey");
    }
  }
  if (invalid.size) throw new Error("공개 설정을 확인하세요 — " + [...invalid].join(", "));
}

function escapeText(text) {
  return text.replaceAll("&", "&amp;").replaceAll("<", "&lt;").replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;").replaceAll("'", "&#39;");
}

function render(path, config, used) {
  const html = source(path).toString()
    .replace(/<!-- preview -->[\s\S]*?<!-- \/preview -->/g, "")
    .replace(/href="\.\.\/(privacy|account-deletion)\/index\.html/g, 'href="../$1/')
    .replace(/<!-- field:(\w+) -->[\s\S]*?<!-- \/field -->/g, (_, key) => {
      if (!Object.hasOwn(config, key)) throw new Error("누락된 공개 항목 — " + key);
      used.add(key);
      const text = escapeText(config[key]);
      if (key === "email") return '<a class="policy-link" href="mailto:' + text + '">' + text + "</a>";
      return text;
    });
  if (/<!-- (?:\/?preview|\/?field)|noindex|출시 전/.test(html)) {
    throw new Error("초안 문구가 남아 있습니다 — " + path);
  }
  return html;
}

export function createSite(config) {
  validate(config);
  const { baseUrl, url, publishableKey } = config;
  const siteOrigin = new URL(baseUrl).origin;
  const used = new Set(["reviewed", "baseUrl", "url", "publishableKey"]);
  const site = new Map();
  // The callback must scrub credentials before any other work. A stale script
  // hash would silently disable cleanup, so fail the export before publishing.
  const confirm = source("confirm/index.html").toString();
  for (const [type, body] of [["script", confirm.match(/<script>([\s\S]*?)<\/script>/)],
    ["style", confirm.match(/<style>([\s\S]*?)<\/style>/)]]) {
    if (!body || !confirm.includes(type + "-src 'sha256-" +
        createHash("sha256").update(body[1]).digest("base64") + "'")) {
      throw new Error("이메일 확인 페이지의 콘텐츠 보안 정책을 확인하세요.");
    }
  }
  site.set("confirm/index.html", confirm);
  site.set("privacy/index.html", render("privacy/index.html", config, used));
  const deletion = render("account-deletion/index.html", config, used)
    .replace(/connect-src [^;]+;/, "connect-src " + url + ";");
  if (!deletion.includes("connect-src " + url + ";") || /localhost|127\.0\.0\.1|\*\.supabase/.test(deletion)) {
    throw new Error("계정 삭제 페이지에 허용할 서버를 확인하세요.");
  }
  for (const key of Object.keys(fields)) {
    if (!used.has(key)) throw new Error("페이지에 반영하지 않은 공개 항목 — " + key);
  }
  site.set("account-deletion/index.html", deletion);
  site.set("account-deletion/config.mjs",
    "export const config = Object.freeze(" + JSON.stringify({ siteOrigin, url, publishableKey }) + ");\n");
  for (const path of ["privacy/style.css", "account-deletion/diary.webp", "account-deletion/main.mjs",
    "account-deletion/service.mjs", "account-deletion/style.css"]) {
    site.set(path, source(path));
  }
  return site;
}

function run() {
  const { values } = parseArgs({ options: {
    config: { type: "string" }, out: { type: "string" }, check: { type: "boolean" },
  } });
  if (!values.config || Boolean(values.out) === Boolean(values.check)) {
    throw new Error("node web/build.mjs --config <경로> (--check | --out <새 폴더>)");
  }
  let config;
  try {
    config = JSON.parse(readFileSync(values.config, "utf8"));
  } catch {
    throw new Error("설정 파일의 경로와 JSON 형식을 확인하세요.");
  }
  const site = createSite(config);
  if (values.out) {
    // Never merge with an old export that might contain the config source or a test fixture.
    mkdirSync(values.out);
    for (const [file, data] of site) {
      const dest = join(values.out, file);
      mkdirSync(dirname(dest), { recursive: true });
      writeFileSync(dest, data, { flag: "wx" });
    }
  }
  const base = config.baseUrl.replace(/\/$/, "");
  console.log(values.check ? "공개 설정 형식 확인" : "정적 파일 생성");
  console.log(base + "/privacy/", base + "/account-deletion/", base + "/confirm/");
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  try {
    run();
  } catch (error) {
    console.error(error.message);
    process.exitCode = 1;
  }
}
