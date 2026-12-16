// Local signing only. This script never uploads to Play or writes an operator's configuration.
import { spawnSync } from "node:child_process";
import { X509Certificate, createHash } from "node:crypto";
import { readFileSync, statSync } from "node:fs";
import { join, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { parseArgs } from "node:util";
import { createSite } from "../web/build.mjs";

const root = fileURLToPath(new URL("../", import.meta.url));
const bundle = join(root, "app/build/outputs/bundle/release/app-release.aab");
const signing = ["CMS_UPLOAD_STORE_FILE", "CMS_UPLOAD_STORE_PASSWORD", "CMS_UPLOAD_KEY_ALIAS", "CMS_UPLOAD_KEY_PASSWORD"];

export function publicInputs(config, env) {
  // Use exactly the same schema and public endpoints as the exported account deletion site.
  createSite(config);
  const mapped = {
    CMS_PUBLIC_SITE_URL: config.baseUrl.replace(/\/$/, ""),
    CMS_RELEASE_SUPABASE_URL: config.url,
    CMS_RELEASE_SUPABASE_PUBLISHABLE_KEY: config.publishableKey,
  };
  for (const [name, value] of Object.entries(mapped)) {
    if (env[name] !== undefined && env[name] !== value) throw Error("공개 설정과 환경변수의 값이 다릅니다. " + name);
  }
  return mapped;
}

export function uploadInputs(env) {
  const missing = signing.filter(name => !env[name]?.trim());
  if (missing.length) throw Error("서명에 필요한 환경변수가 없습니다. " + missing.join(", "));
  const path = resolve(env.CMS_UPLOAD_STORE_FILE);
  if (!statSync(path, { throwIfNoEntry: false })?.isFile()) throw Error("업로드 키 파일을 찾을 수 없습니다.");
  return { ...env, CMS_UPLOAD_STORE_FILE: path };
}

function sign(env) {
  const run = (tool, args, message) => {
    const out = spawnSync(tool, args, { cwd: root, env, maxBuffer: 16 * 1024 * 1024 });
    if (out.error || out.status !== 0) throw Error(message);
    return out.stdout;
  };
  const store = run("keytool", ["-exportcert", "-keystore", env.CMS_UPLOAD_STORE_FILE, "-alias",
    env.CMS_UPLOAD_KEY_ALIAS, "-storepass:env", "CMS_UPLOAD_STORE_PASSWORD"], "업로드 인증서를 확인할 수 없습니다.");
  const expected = new X509Certificate(store);
  if (Date.parse(expected.validTo) <= Date.now() || Date.parse(expected.validFrom) > Date.now()) {
    throw Error("업로드 인증서의 유효 기간을 확인하세요.");
  }
  console.log("공개 설정을 확인했습니다. 이 컴퓨터에서 앱 번들을 빌드하고 서명합니다.");
  run("./gradlew", ["--no-daemon", "--no-configuration-cache", "--no-build-cache", "--console=plain",
    "-PcmsSignUpload=true", ":app:bundleRelease"], "서명 빌드가 실패했습니다. 서명 설정과 Android 빌드 환경을 확인하세요.");
  const report = run("jarsigner", ["-J-Duser.language=en", "-verify", bundle], "앱 번들 서명 검증에 실패했습니다.");
  const info = run("keytool", ["-printcert", "-rfc", "-jarfile", bundle], "앱 번들 인증서를 읽을 수 없습니다.");
  const pem = info.toString().match(/-----BEGIN CERTIFICATE-----[\s\S]*?-----END CERTIFICATE-----/g);
  if (!report.toString().includes("jar verified.") || !pem ||
      new X509Certificate(pem[0]).fingerprint256 !== expected.fingerprint256) {
    throw Error("앱 번들의 서명과 지정한 업로드 인증서가 일치하지 않습니다.");
  }
  console.log("서명 확인 완료 · Play에 업로드하지 않았습니다.");
  console.log(bundle, createHash("sha256").update(readFileSync(bundle)).digest("hex"));
}

function main() {
  const { values } = parseArgs({ options: { config: { type: "string" }, check: { type: "boolean" }, sign: { type: "boolean" } } });
  if (!values.config || Boolean(values.check) === Boolean(values.sign)) {
    throw Error("node release/bundle.mjs --config <publication.json> --check | --sign");
  }
  let config;
  try { config = JSON.parse(readFileSync(resolve(values.config), "utf8")); }
  catch { throw Error("공개용 설정 파일을 읽을 수 없습니다."); }
  const mapped = publicInputs(config, process.env);
  const env = uploadInputs({ ...process.env, ...mapped });
  if (values.check) {
    console.log("웹과 앱의 공개 설정, 서명 환경변수와 파일 경로를 확인했습니다. 서명이나 업로드는 실행하지 않았습니다.");
  } else {
    sign(env);
  }
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  try { main(); }
  catch (err) { console.error(err.message); process.exitCode = 1; }
}
