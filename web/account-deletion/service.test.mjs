import test from "node:test";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { config } from "./config.mjs";
import { DeletionFlow, RequestFailure, settings, supportLink } from "./service.mjs";

const origin = "http://localhost:4173";
const local = { url: "http://127.0.0.1:54321", publishableKey: "sb_publishable_local_fixture" };
const me = "fa116000-aaaa-4000-b000-000000000011";
const other = "fa116000-aaaa-4000-b000-000000000012";
const family = "fa116000-aaaa-4000-b000-000000000013";
const address = "adult@example.invalid";
const testPassword = "just a fixture";
const auth = "auth/v1/token?grant_type=password";
const state = "rest/v1/rpc/family_state";
const remove = "rest/v1/rpc/family_delete_account";
const logout = "auth/v1/logout?scope=local";
const token = "test_access";
const reason = (code) => (error) => error instanceof RequestFailure && error.message === code;

function makeScope(role = null) {
  return {
    user_id: me,
    profile: role ? { display_name: "내 이름" } : null,
    family_id: role ? family : null,
    scope_version: role ? 8 : 0,
    role,
    members: role ? [
      { id: me, role }, { id: other, role: role === "admin" ? "guardian" : "admin" },
    ] : [],
    children: role ? [{ nickname: "숨긴 이름" }] : [],
    diary_count: role ? 2 : 0,
    pending_transfer_to: null,
    join_status: null,
  };
}

function setup(scope, change = {}) {
  const calls = [];
  const send = async (url, options) => {
    assert.ok(url.startsWith(local.url + "/"));
    const route = url.slice(local.url.length + 1);
    calls.push({ route, options });
    if (Object.hasOwn(change, route)) return change[route](calls.filter((x) => x.route === route).length);
    if (route === auth) {
      return Response.json({ user: { id: me, email: address }, access_token: token, refresh_token: "discard" });
    }
    if (route === state) return Response.json(scope);
    if (route === remove) return Response.json({ status: "requested" });
    if (route === logout) return new Response(null, { status: 204 });
    throw new Error("unexpected route");
  };
  const flow = new DeletionFlow(local, origin, send);
  const signIn = () => flow.signIn(address, testPassword);
  const review = () => flow.review({ account: true, closeFamily: scope.role === "admin" });
  return { flow, signIn, review, calls };
}

test("unconfigured site collects no form values and makes zero calls", async () => {
  let requests = 0;
  const flow = new DeletionFlow(config, origin, () => { requests++; });
  assert.equal(flow.configured, false);
  await assert.rejects(flow.signIn(address, testPassword), reason("unconfigured"));
  await assert.rejects(flow.submit(), reason("confirmation_required"));
  assert.equal(requests, 0);
  const read = (file) => readFile(new URL(file, import.meta.url), "utf8");
  const html = await read("index.html");
  assert.doesNotMatch(html.split("<template")[0], /<(form|input)\b/);
  assert.match(html, /form-action 'none'/);
  const scripts = await read("main.mjs") + await read("service.mjs");
  assert.doesNotMatch(scripts, /localStorage|sessionStorage|indexedDB|document\.cookie|innerHTML|console\.|location\.(search|hash)|URLSearchParams/);
});

test("only a fixed Supabase origin and a publishable key can enable requests", () => {
  assert.equal(settings(local, origin).local, true);
  assert.equal(settings({ ...local, url: "https://project.supabase.co" }, "https://account.example").local, false);
  for (const url of [
    "https://project.supabase.co.attacker.invalid", "https://name@project.supabase.co",
    "https://project.supabase.co?url=other", "https://project.supabase.co#token", "http://project.supabase.co",
    "http://127.0.0.1:65536", "http://127.0.0.1:54321/path", "file:///tmp/app",
  ]) assert.equal(settings({ ...local, url }, origin), null);
  assert.equal(settings(local, "https://account.example"), null);
  assert.equal(settings(local, "null"), null);
  for (const publishableKey of ["", "sb_secret_fixture", "legacy-token"]) {
    assert.equal(settings({ ...local, publishableKey }, origin), null);
  }
});

test("operator link defaults to the distribution channel and never includes supplied account details", async () => {
  const site = "https://accounts.example";
  const support = site + "/support";
  assert.equal(supportLink(config.supportUrl, site), null);
  assert.equal(supportLink(support, site), support);
  for (const url of [
    "https://third-party.invalid/support", "https://accounts.example.other.invalid/support",
    "https://user@accounts.example/support", "http://accounts.example/support",
    "javascript:alert(1)", support + "?email=private", support + "#token",
  ]) assert.equal(supportLink(url, site), null);
  const html = await readFile(new URL("index.html", import.meta.url), "utf8");
  assert.match(html, /개발자 연락처/);
  assert.match(html, /앱 지원/);
  assert.match(html, /휴대폰 앱에서 이 계정이 로그아웃/);
  assert.match(html, /로그인 후 ‘삭제 범위를 확인해 주세요’ 화면이 다시 나오면/);
  assert.match(html, /로그인에 실패하면 접수 여부를 알 수 없어요/);
  assert.match(html, /‘삭제 요청 접수 문의’를 이용해 주세요/);
  assert.match(html, /id="check-again"/);
});

test("password authentication precedes review, without persisting an Auth session", async () => {
  const { flow, signIn, calls } = setup(makeScope("viewer"));
  const view = await signIn();
  assert.deepEqual(calls.map((call) => call.route), [auth, state]);
  assert.deepEqual(JSON.parse(calls[0].options.body), { email: address, password: testPassword });
  assert.equal(calls[0].options.headers.Authorization, undefined);
  assert.equal(calls[1].options.headers.Authorization, "Bearer " + token);
  for (const { options } of calls) {
    assert.equal(options.method, "POST");
    assert.equal(options.credentials, "omit");
    assert.equal(options.cache, "no-store");
    assert.equal(options.redirect, "error");
    assert.equal(options.referrerPolicy, "no-referrer");
    assert.equal(options.headers.apikey, local.publishableKey);
  }
  assert.ok(!JSON.stringify(view).includes(address));
  assert.doesNotMatch(JSON.stringify(view), /test_access|discard|숨긴 이름|내 이름/);
  assert.equal(JSON.stringify(flow), "{}");
  flow.cancel();
  assert.equal(calls.at(-1).route, logout);
  await assert.rejects(flow.submit(), reason("confirmation_required"));
});

for (const role of [null, "guardian", "viewer", "admin"]) {
  test("review and final action are separate for " + (role ?? "an independent adult"), async () => {
    const { flow, signIn, review, calls } = setup(makeScope(role));
    const details = await signIn();
    assert.equal(details.role, role);
    await assert.rejects(flow.submit(), reason("confirmation_required"));
    assert.throws(() => flow.review({ account: false, closeFamily: role === "admin" }), reason("confirmation_required"));
    assert.throws(() => flow.review({ account: true, closeFamily: role !== "admin" }), reason("confirmation_required"));
    review();
    flow.back();
    await assert.rejects(flow.submit(), reason("confirmation_required"));
    review();
    assert.equal(calls.length, 2);
    const submitted = flow.submit();
    await assert.rejects(flow.submit(), reason("confirmation_required"));
    await submitted;
    assert.deepEqual(calls.map((call) => call.route), [auth, state, state, remove, logout]);
    assert.deepEqual(JSON.parse(calls[3].options.body), {
      p_family_id: role ? family : null, p_scope_version: role ? 8 : 0,
      p_confirm: true, p_close: role === "admin",
    });
    await assert.rejects(flow.submit(), reason("confirmation_required"));
  });
}

test("an unapproved invitation has no family closure scope", async () => {
  const invited = { ...makeScope(), join_status: "accepted" };
  const { signIn, flow } = setup(invited);
  assert.equal((await signIn()).joining, true);
  assert.throws(() => flow.review({ account: true, closeFamily: true }), reason("confirmation_required"));
  flow.cancel();
});

test("an ambiguous identity or changed audience blocks the destructive RPC", async () => {
  const initial = makeScope("admin");
  for (const change of [
    { user_id: other }, { family_id: other }, { scope_version: 9 }, { scope_version: null },
    { members: [] }, { role: "unknown" }, makeScope("viewer"), { diary_count: 3 },
    { pending_transfer_to: other }, makeScope(),
  ]) {
    const { flow, signIn, review, calls } = setup(initial, {
      [state]: (n) => Response.json(n === 1 ? initial : { ...initial, ...change }),
    });
    await signIn();
    review();
    await assert.rejects(flow.submit(), /invalid_state|scope_changed/);
    assert.ok(!calls.some((call) => call.route === remove));
  }
});

test("a late scope response cannot submit after leaving the page", async () => {
  const pending = Promise.withResolvers();
  const initial = makeScope("guardian");
  const { flow, signIn, review, calls } = setup(initial, {
    [state]: (n) => n === 1 ? Response.json(initial) : pending.promise,
  });
  await signIn();
  review();
  const response = flow.submit();
  flow.cancel();
  pending.resolve(Response.json(initial));
  await assert.rejects(response);
  assert.ok(!calls.some((call) => call.route === remove));
});

test("the server still checks scope after the last read, and a lost receipt never retries", async () => {
  for (const [handler, error] of [
    [() => Response.json({ message: "scope_changed" }, { status: 400 }), "scope_changed"],
    [() => Response.json({ status: "ok" }), "uncertain"],
    [() => { throw new Error("private server detail"); }, "uncertain"],
  ]) {
    const { flow, signIn, review, calls } = setup(makeScope("admin"), { [remove]: handler });
    await signIn();
    review();
    await assert.rejects(flow.submit(), reason(error));
    assert.equal(calls.filter((call) => call.route === remove).length, 1);
    await assert.rejects(flow.submit(), reason("confirmation_required"));
  }
});

test("authentication failures never forward sensitive server text or issue an RPC", async () => {
  const { signIn, calls } = setup(makeScope(), {
    [auth]: () => Response.json({ message: "private server detail" }, { status: 400 }),
  });
  await assert.rejects(signIn(), reason("credentials"));
  assert.deepEqual(calls.map((call) => call.route), [auth]);
});

test("login distinguishes a service outage and rate limiting from invalid credentials", async () => {
  for (const [status, message] of [[503, "unavailable"], [429, "rate_limit"], [401, "credentials"]]) {
    const { signIn, calls } = setup(makeScope(), {
      [auth]: () => Response.json({}, { status }),
    });
    await assert.rejects(signIn(), reason(message));
    assert.deepEqual(calls.map((call) => call.route), [auth]);
  }
});
