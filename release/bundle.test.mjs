import test from "node:test";
import assert from "node:assert/strict";
import { fileURLToPath } from "node:url";
import { spawnSync } from "node:child_process";
import { publicInputs, uploadInputs } from "./bundle.mjs";
import { fixture } from "../web/test-config.mjs";

test("derive the app inputs from the reviewed deletion site without reading the debug project", () => {
  const config = fixture();
  const actual = publicInputs({ ...config, baseUrl: config.baseUrl + "/" }, { CMS_DEBUG_SUPABASE_URL: "http://10.0.2.2:54321" });
  assert.deepEqual(actual, {
    CMS_PUBLIC_SITE_URL: config.baseUrl,
    CMS_RELEASE_SUPABASE_URL: config.url,
    CMS_RELEASE_SUPABASE_PUBLISHABLE_KEY: config.publishableKey,
  });
  for (const key of Object.keys(actual)) {
    assert.throws(() => publicInputs(config, { [key]: "mismatch" }), new RegExp(key));
  }
});

test("unreviewed policy and a private key can never supply release settings", () => {
  assert.throws(() => publicInputs({ ...fixture(), reviewed: false }, {}), /reviewed/);
  assert.throws(() => publicInputs({ ...fixture(), publishableKey: "sb_secret_local_fake" }, {}), /publishableKey/);
});

test("missing upload inputs only report names", () => {
  assert.throws(() => uploadInputs({ CMS_UPLOAD_STORE_PASSWORD: "synthetic_value" }), error =>
    error.message.includes("CMS_UPLOAD_KEY_ALIAS") && !error.message.includes("synthetic_value"));
  assert.throws(() => uploadInputs({
    CMS_UPLOAD_STORE_PASSWORD: "synthetic", CMS_UPLOAD_KEY_PASSWORD: "synthetic",
    CMS_UPLOAD_KEY_ALIAS: "fake", CMS_UPLOAD_STORE_FILE: fileURLToPath(new URL("./", import.meta.url)),
  }), /키 파일/);
});

test("the command defaults to no signing and the blank publication file cannot trigger Gradle", () => {
  const tool = fileURLToPath(new URL("bundle.mjs", import.meta.url));
  const blank = fileURLToPath(new URL("../web/publication.example.json", import.meta.url));
  for (const extra of [[], ["--check"], ["--sign"], ["--check", "--sign"]]) {
    const res = spawnSync(process.execPath, [tool, "--config", blank, ...extra], { encoding: "utf8", env: {} });
    assert.equal(res.status, 1);
    assert.match(res.stderr, /공개 설정|--config/);
    assert.equal(res.stdout, "");
  }
});
