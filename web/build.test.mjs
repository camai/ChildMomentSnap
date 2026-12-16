import test from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { tmpdir } from "node:os";
import { fileURLToPath } from "node:url";
import { runInNewContext } from "node:vm";
import { createSite } from "./build.mjs";
import { example, fixture } from "./test-config.mjs";
import { config } from "./account-deletion/config.mjs";
import { settings } from "./account-deletion/service.mjs";

const raw = (path) => readFileSync(new URL(path, import.meta.url), "utf8");

test("source pages identify a draft, block indexing and have no real login destination", () => {
  for (const path of ["privacy/index.html", "account-deletion/index.html"]) {
    const html = raw(path);
    assert.match(html, /출시 전/);
    assert.match(html, /name="robots" content="noindex,nofollow"/);
    assert.doesNotMatch(html, /href="mailto:/);
  }
  assert.equal(settings(config, "https://site.moments.fixture"), null);
  assert.doesNotMatch(raw("privacy/index.html"), /<script|<form|<input|(?:src|href)="https?:/);
});

test("every publication field is mandatory, including operator review", () => {
  assert.throws(() => createSite(example), /reviewed.*operator.*policyHistory/);
  for (const key of Object.keys(example)) {
    const missing = fixture();
    delete missing[key];
    assert.throws(() => createSite(missing), new RegExp(key));
    assert.throws(() => createSite({ ...fixture(), [key]: example[key] }), new RegExp(key));
  }
});

test("configuration rejects placeholders, unsafe URLs, credentials, and invalid dates", () => {
  for (const [key, values] of Object.entries({
    reviewed: [false, "true", 1],
    unknown: ["x"],
    operator: ["", " ", "담당자 미정", "TODO", "sb_secret_example", "service_role"],
    privacyContact: ["a\u202e", ["name"]],
    baseUrl: [
      "http://plain.fixture", "https://localhost", "https://127.0.0.1", "https://site.example.com",
      "https://site.fixture:8443", "https://user@site.fixture", "https://site.fixture/../test",
      "https://site.fixture//test", "https://site.fixture/path?token=x", "https://site.fixture/#x",
      "https://site.fixture/p%2Fhelp", "https://site.fixture/path.with.dots",
    ],
    url: ["http://localhost:54321", "https://example.net", "https://proj.supabase.co/rest/v1"],
    publishableKey: ["sb_secret_x", "sb_publishable_x;alert(1)", "eyJ.jwt.key"],
    email: ["test@example.org", "a@localhost", "a@b.c?subject=hi", "a@b.co\ncc:user@b.co"],
    effectiveDate: ["2026-02-29", "2026-6-03", "20261201"],
  })) {
    for (const value of values) assert.throws(() => createSite({ ...fixture(), [key]: value }));
  }
});

test("public pages work at site root and under an Android-compatible path", () => {
  for (const suffix of ["", "/", "/moments-v1/KR_1", "/moments-v1/KR_1/"]) {
    const input = fixture();
    input.baseUrl = new URL(input.baseUrl).origin + suffix;
    const site = createSite(input);
    const privacy = site.get("privacy/index.html");
    const deletion = site.get("account-deletion/index.html");
    for (const html of [privacy, deletion]) {
      assert.doesNotMatch(html, /<!--|출시 전|미정|정해지지|확인 전|noindex|검토하고 있어요/);
      assert.ok(html.includes('href="mailto:' + input.email + '"'));
      for (const key of ["reportRetention", "deletionTime", "backupLogs"]) assert.ok(html.includes(input[key]));
    }
    assert.match(privacy, /href="\.\.\/account-deletion\/"/);
    assert.match(deletion, /href="\.\.\/privacy\/#retention"/);
    assert.ok(deletion.includes("connect-src " + input.url + ";"));
    assert.doesNotMatch(deletion, /localhost|127\.0\.0\.1|\*\.supabase/);
    for (const id of ["reporting", "contact", "retention"]) {
      assert.ok(privacy.includes('id="' + id + '"'));
    }
    for (const [, target] of privacy.matchAll(/href="#([^"]+)"/g)) {
      assert.ok(privacy.includes('id="' + target + '"'));
    }
    const released = JSON.parse(site.get("account-deletion/config.mjs").match(/Object\.freeze\((.*)\);/)[1]);
    const origin = new URL(input.baseUrl).origin;
    assert.deepEqual(released, { siteOrigin: origin, url: input.url, publishableKey: input.publishableKey });
    assert.ok(settings(released, origin));
    assert.equal(settings(released, "https://wrong.moments.fixture"), null);
    assert.equal(settings(released, "http://localhost:8000"), null);
  }
});

test("configured statements are plain text, not executable HTML", () => {
  const input = { ...fixture(), operator: '가족 & 기록 <script>alert("x")</script>' };
  const html = createSite(input).get("privacy/index.html");
  assert.match(html, /가족 &amp; 기록 &lt;script&gt;alert\(&quot;x&quot;\)&lt;\/script&gt;/);
  assert.doesNotMatch(html, /<script/);
});

test("confirmation is self-contained and discards the callback without reading it", () => {
  const html = createSite(fixture()).get("confirm/index.html");
  assert.equal(html, raw("confirm/index.html"));
  assert.match(html, /name="referrer" content="no-referrer"/);
  assert.match(html, /default-src 'none'; script-src 'sha256-[^']+'; style-src 'sha256-[^']+'; base-uri 'none'; form-action 'none'/);
  assert.ok(html.indexOf("Content-Security-Policy") < html.indexOf("<script>"));
  assert.doesNotMatch(html, /\b(?:src|href|action)=|<form|<input|<iframe|<img|<link|url\(|@import|unsafe-inline/i);
  assert.match(html, /이메일 인증 결과를 확인할 수 없어요/);
  assert.match(html, /기존 계정으로 로그인/);
  const scripts = [...html.matchAll(/<script>([\s\S]*?)<\/script>/g)];
  assert.equal(scripts.length, 1);
  const code = scripts[0][1];
  assert.match(code, /^try\s*\{\s*history\.replaceState\(null, "", location\.pathname\);/);
  assert.doesNotMatch(code, /search|hash|href|URL|storage|cookie|console|fetch|beacon|postMessage/i);
  for (const fail of [false, true]) {
    const calls = [];
    const document = { documentElement: { className: "" } };
    const history = { replaceState(...args) {
      calls.push(args);
      if (fail) throw new Error("history unavailable");
    } };
    runInNewContext(code, { document, history, location: { pathname: "/help/ko/confirm/" } });
    assert.deepEqual(calls, [[null, "", "/help/ko/confirm/"]]);
    assert.equal(document.documentElement.className, fail ? "" : "cleared");
  }
});

test("Korean confirmation email only links to Supabase's verification URL", () => {
  const mail = raw("../supabase/templates/confirmation.html");
  assert.match(mail, /<html lang="ko">/);
  assert.match(mail, /<title>Moments 육아일기 가입 이메일을 확인해 주세요<\/title>/);
  assert.equal(mail.match(/href=/g)?.length, 1);
  assert.equal(mail.match(/\{\{/g)?.length, 1);
  assert.match(mail, /href="\{\{ \.ConfirmationURL \}\}"/);
  assert.doesNotMatch(mail, /src=|https?:|<script|<form|<input|<iframe|<img/i);
});

test("CLI only creates a new allowlisted export after validation and prints no keys", (t) => {
  const dir = mkdtempSync(join(tmpdir(), "cms-web-test-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const script = fileURLToPath(new URL("build.mjs", import.meta.url));
  const file = join(dir, "config.json");
  const out = join(dir, "export");
  const run = (...args) => spawnSync(process.execPath, [script, "--config", file, ...args], { encoding: "utf8" });
  writeFileSync(file, JSON.stringify(example));
  assert.equal(run("--out", out).status, 1);
  assert.deepEqual(readdirSync(dir), ["config.json"]);
  writeFileSync(file, JSON.stringify(fixture()));
  const check = run("--check");
  assert.equal(check.status, 0);
  assert.deepEqual(readdirSync(dir), ["config.json"]);
  assert.equal(run("--check", "--out", out).status, 1);
  const result = run("--out", out);
  assert.equal(result.status, 0);
  assert.doesNotMatch(result.stdout + result.stderr, /sb_publishable|@/);
  assert.deepEqual(readdirSync(out, { recursive: true }).sort(), [
    "account-deletion", "account-deletion/config.mjs", "account-deletion/diary.webp",
    "account-deletion/index.html", "account-deletion/main.mjs", "account-deletion/service.mjs",
    "account-deletion/style.css", "confirm", "confirm/index.html", "privacy", "privacy/index.html", "privacy/style.css",
  ]);
  assert.equal(run("--out", out).status, 1);
});
