import { createHandler } from "./handler.ts";
import { sanitizedJpeg } from "./jpeg.ts";
import { readPolicy, type Transport } from "./policy.ts";

function assert(
  condition: unknown,
  description = "assertion failed",
): asserts condition {
  if (!condition) throw new Error(description);
}

function equal(actual: unknown, expected: unknown) {
  assert(JSON.stringify(actual) === JSON.stringify(expected), "values differ");
}

const account = "00000000-0000-4000-8000-000000000001";
const requestId = "00000000-0000-4000-8000-000000000002";
const resetAt = "2088-12-31T15:00:00Z";
const transcript = "눈사람을 만들었다";
const draft = "함께 눈사람을 만들었다.";
// Synthetic JPEG sections exercise the transport boundary without a family photo.
const frame = "\xff\xc0\0\x0b\x08\0\x01\0\x01\x01\x01\x11\0";
const scan = "\xff\xda\0\x08\x01\x01\0\0\x3f\0\x7f\xff\0\x02";
const image = "\xff\xd8" + frame + scan + "\xff\xd9";
const exif = "Exif\0\0GPS-TEST";
const photoBase64 = btoa(
  "\xff\xd8\xff\xe1\0" + String.fromCharCode(exif.length + 2) + exif +
    "\xff\xfe\0\x06note" + image.slice(2),
);

const env: Record<string, string> = {
  SUPABASE_URL: "https://project.invalid",
  SUPABASE_ANON_KEY: "test-public",
  SUPABASE_SERVICE_ROLE_KEY: "test-service",
  AI_PAID_GEMINI_APPROVED: "true",
  GEMINI_API_KEY: "test-provider",
  GEMINI_MODEL: "gemini-synthetic",
  AI_PROCESSING_COUNTRIES: "테스트 국가",
  AI_POLICY_NOTICE: "테스트용 처리 조건",
  AI_POLICY_VERSION: "test-1",
  AI_MONTHLY_LIMIT: "3",
  AI_CALL_COST_MICRO_USD: "2",
  AI_MONTHLY_BUDGET_MICRO_USD: "100",
  AI_ALERT_MICRO_USD: "80",
};

const success = () =>
  Response.json({
    candidates: [{
      finishReason: "STOP",
      content: {
        parts: [{ thought: true, text: "internal" }, { text: draft }],
      },
    }],
  });

class Fixture {
  config = { ...env };
  authStatus = 200;
  anonymous = false;
  authCalls = 0;
  authHeaders?: Headers;
  rpcHeaders?: Headers;
  events: Record<string, string | number | null>[] = [];
  calls: { url: string; init: RequestInit }[] = [];
  rpcCode: (action: string) => string = () => "OK";
  consented: (action: string) => boolean = (action) => action !== "revoke";
  provider: (init: RequestInit) => Promise<Response> = () =>
    Promise.resolve(success());
  read = (name: string) => this.config[name];

  send: Transport = (url, init) => {
    if (url === this.config.SUPABASE_URL + "/auth/v1/user") {
      this.authCalls++;
      this.authHeaders = new Headers(init.headers);
      equal(
        new Headers(init.headers).get("authorization"),
        "Bearer test-session",
      );
      return Promise.resolve(
        Response.json({ id: account, is_anonymous: this.anonymous }, {
          status: this.authStatus,
        }),
      );
    }
    if (url === this.config.SUPABASE_URL + "/rest/v1/rpc/ai_draft_event") {
      const input = JSON.parse(String(init.body));
      this.events.push(input);
      const headers = new Headers(init.headers);
      this.rpcHeaders = headers;
      assert(headers.get("authorization") !== "Bearer test-session");
      assert(
        !String(init.body).includes(transcript) &&
          !String(init.body).includes(photoBase64),
      );
      return Promise.resolve(Response.json({
        code: this.rpcCode(input.p_action),
        enabled: !!input.p_policy_version,
        consented: !!input.p_policy_version && this.consented(input.p_action),
        remaining: !input.p_policy_version
          ? 0
          : input.p_action === "ack"
          ? 2
          : 3,
        resetAt,
      }));
    }
    if (
      url ===
        "https://generativelanguage.googleapis.com/v1beta/models/gemini-synthetic:generateContent"
    ) {
      this.calls.push({ url, init });
      return this.provider(init);
    }
    throw new Error("unexpected destination");
  };

  get actions() {
    return this.events.map((e) => e.p_action);
  }

  async input() {
    const policy = await readPolicy(this.read);
    assert(policy);
    return {
      action: "generate",
      requestId,
      policyVersion: policy.version,
      photoBase64,
      transcript,
      confirmed: true,
    };
  }

  post(
    input: unknown,
    options: {
      auth?: boolean;
      signal?: AbortSignal;
      timeout?: number;
      poll?: number;
    } = {},
  ) {
    const headers = new Headers({ "content-type": "application/json" });
    if (options.auth !== false) {
      headers.set("Authorization", "Bearer test-session");
    }
    const handler = createHandler(this.read, this.send, {
      checkMs: options.poll ?? 750,
      deadlineMs: options.timeout ?? 10_000,
    });
    return handler(
      new Request("https://project.invalid/functions/v1/diary-draft", {
        method: "POST",
        headers,
        body: JSON.stringify(input),
        signal: options.signal,
      }),
    );
  }
}

Deno.test("missing provider approval, pricing, limits or disclosure disable generation", async () => {
  for (
    const key of Object.keys(env).filter((key) => !key.startsWith("SUPABASE"))
  ) {
    const f = new Fixture();
    const input = await f.input();
    delete f.config[key];
    equal(await readPolicy(f.read), null);
    const status = await (await f.post({ action: "status" })).json();
    assert(
      !status.enabled && status.monthlyLimit === null &&
        status.remaining === 0 && !status.notice &&
        !status.policyVersion,
    );
    equal((await f.post(input)).status, 503);
    equal(f.calls.length, 0);
    equal(f.actions, ["status"]);
  }
  const f = new Fixture();
  f.config.AI_MONTHLY_LIMIT = "-1";
  equal(await readPolicy(f.read), null);
  f.config.AI_MONTHLY_LIMIT = "1";
  f.config.AI_ALERT_MICRO_USD = "101";
  equal(await readPolicy(f.read), null);
});

Deno.test("the monthly allowance comes from the server and must cover the reported remainder", async () => {
  const f = new Fixture();
  f.config.AI_MONTHLY_LIMIT = "8";
  const status = await (await f.post({ action: "status" })).json();
  equal(status.monthlyLimit, 8);
  equal(status.remaining, 3);
  equal(status.resetAt, resetAt);
  f.config.AI_MONTHLY_LIMIT = "2";
  equal((await f.post({ action: "status" })).status, 503);
  equal(f.calls.length, 0);
});

Deno.test("invalid credentials and redirected model aliases are disabled before dispatch", async () => {
  for (
    const model of [
      "gemini-flash-latest",
      "gemini-2.5-flash",
      "gemini-2.5-pro",
      "gemini-unsafe/path",
      "gemini-a..b",
    ]
  ) {
    const f = new Fixture();
    const input = await f.input();
    f.config.GEMINI_MODEL = model;
    equal((await f.post(input)).status, 503);
    equal(f.calls.length, 0);
  }
  const f = new Fixture();
  const before = await f.input();
  f.config.GEMINI_MODEL = "gemini-3.5-flash-lite";
  const after = await f.input();
  assert(before.policyVersion !== after.policyVersion);
  equal((await f.post(before)).status, 403);
  f.config.GEMINI_API_KEY = "header\nvalue";
  equal(await readPolicy(f.read), null);
  equal(f.calls.length, 0);
});

Deno.test("unauthenticated and forged identities cannot reserve or dispatch", async () => {
  const f = new Fixture();
  const input = await f.input();
  equal((await f.post(input, { auth: false })).status, 401);
  equal(f.authCalls, 0);
  f.authStatus = 401;
  equal((await f.post(input)).status, 401);
  f.authStatus = 200;
  f.anonymous = true;
  equal((await f.post(input)).status, 401);
  f.anonymous = false;
  equal((await f.post({ ...input, userId: account })).status, 400);
  equal((await f.post({ ...input, monthlyLimit: 999 })).status, 400);
  equal(f.actions, []);
  equal(f.calls.length, 0);
});

Deno.test("Supabase Auth receives the user JWT, only the private RPC receives the secret", async () => {
  for (const modern of [false, true]) {
    const f = new Fixture();
    if (modern) {
      f.config.SUPABASE_PUBLISHABLE_KEYS = JSON.stringify({
        default: "sb_publishable_mock",
      });
      f.config.SUPABASE_SECRET_KEYS = JSON.stringify({
        default: "sb_secret_mock",
      });
    }
    const response = await f.post(await f.input());
    equal(response.status, 200);
    equal(
      f.authHeaders?.get("apikey"),
      modern ? "sb_publishable_mock" : "test-public",
    );
    equal(f.authHeaders?.get("authorization"), "Bearer test-session");
    equal(
      f.rpcHeaders?.get("apikey"),
      modern ? "sb_secret_mock" : "test-service",
    );
    equal(
      f.rpcHeaders?.get("authorization"),
      modern ? null : "Bearer test-service",
    );
    const provider = new Headers(f.calls[0].init.headers);
    assert(!provider.has("authorization") && !provider.has("apikey"));
    assert(
      !/sb_secret_mock|test-service|test-provider|test-session/.test(
        await response.text(),
      ),
    );
  }
});

Deno.test("policy changes require fresh consent and revocation works while disabled", async () => {
  const f = new Fixture();
  const input = await f.input();
  const status = await (await f.post({ action: "status" })).json();
  equal(status.policyVersion, input.policyVersion);
  assert(
    status.notice.includes("55일") && status.notice.includes("테스트 국가"),
  );
  equal(
    (await f.post({ action: "consent", policyVersion: status.policyVersion }))
      .status,
    200,
  );
  f.config.AI_POLICY_NOTICE = "바뀐 처리 조건";
  equal((await f.post(input)).status, 403);
  equal(
    (await f.post({ action: "consent", policyVersion: status.policyVersion }))
      .status,
    403,
  );
  delete f.config.GEMINI_API_KEY;
  equal((await f.post({ action: "revoke" })).status, 200);
  equal(f.actions, ["status", "consent", "revoke"]);
  equal(f.calls.length, 0);
});

Deno.test("invalid photos, extra audio, and unconfirmed or empty text never reach generation", async () => {
  equal(sanitizedJpeg(photoBase64), btoa(image));
  equal(sanitizedJpeg(btoa(image + image)), null);
  equal(sanitizedJpeg(btoa(image.slice(0, -2))), null);
  for (const index of [7, 9]) {
    const resized = (size: number) =>
      btoa(
        image.slice(0, index) +
          String.fromCharCode(size >> 8, size & 255) + image.slice(index + 2),
      );
    equal(sanitizedJpeg(resized(1537)), resized(1537));
    equal(sanitizedJpeg(resized(1538)), null);
  }
  equal(sanitizedJpeg("A".repeat(2_800_000)), null);
  const f = new Fixture();
  const input = await f.input();
  for (
    const patch of [
      { confirmed: false },
      { transcript: " " },
      { transcript: "한".repeat(2001) },
      { photoBase64: "not a photo" },
      { requestId: "local-id" },
      { audio: "raw" },
      { photoBase64: "A".repeat(2_850_000) },
    ]
  ) equal((await f.post({ ...input, ...patch })).status, 400);
  equal(f.calls.length, 0);
  equal(f.actions, []);
});

Deno.test("only confirmed text and stripped JPEG reach Gemini, only metadata reaches SQL", async () => {
  const f = new Fixture();
  const input = await f.input();
  const response = await f.post(input);
  equal(response.status, 200);
  equal(response.headers.get("cache-control"), "no-store");
  const data = await response.json();
  equal(data.draft, draft);
  equal(data.monthlyLimit, 3);
  equal(data.remaining, 3);
  equal(data.requestId, requestId);
  equal(data.deliveryId, f.events[0].p_attempt_id);
  equal(f.actions, ["start", "check", "deliver"]);
  assert(
    f.events.every((e) =>
      e.p_user_id === account && e.p_request_id === requestId
    ),
  );
  assert(f.events.every((e) => e.p_attempt_id === f.events[0].p_attempt_id));
  assert(!JSON.stringify(f.events).includes(draft));
  equal(f.calls.length, 1);
  const { url, init } = f.calls[0];
  equal(init.redirect, "error");
  assert(!url.includes("test-provider") && !url.includes("test-session"));
  const headers = new Headers(init.headers);
  equal(headers.get("x-goog-api-key"), "test-provider");
  assert(!headers.has("authorization"));
  const body = JSON.parse(String(init.body));
  equal(body.generationConfig, { candidateCount: 1, maxOutputTokens: 1024 });
  equal(body.contents, [{
    role: "user",
    parts: [{ inlineData: { mimeType: "image/jpeg", data: btoa(image) } }, {
      text: transcript,
    }],
  }]);
  assert(body.systemInstruction.parts[0].text.includes("추측하지"));
  assert(
    !String(init.body).includes(account) &&
      !String(init.body).includes(requestId),
  );
});

Deno.test("provider metadata and hidden thoughts remain server-side", async () => {
  const f = new Fixture();
  f.provider = () =>
    Promise.resolve(Response.json({
      modelVersion: "gemini-synthetic-001",
      usageMetadata: { totalTokenCount: 800 },
      candidates: [{
        finishReason: "STOP",
        safetyRatings: [{ blocked: false }],
        content: {
          role: "model",
          parts: [
            { thought: true, text: "hidden" },
            { text: "함께 ", thoughtSignature: "signature" },
            { text: "눈사람을 만들었다." },
          ],
        },
      }],
    }));
  const response = await f.post(await f.input());
  equal(response.status, 200);
  const data = await response.json();
  equal(data.draft, draft);
  assert(
    !/usageMetadata|modelVersion|hidden|signature/.test(JSON.stringify(data)),
  );
});

Deno.test("blocked, rerouted, ambiguous and non-diary responses never reach the app", async () => {
  const candidate = {
    finishReason: "STOP",
    content: { role: "model", parts: [{ text: draft }] },
  };
  const wrongParts = [
    [{ thought: true, text: draft }],
    [{ thought: "false", text: draft }],
    [{ text: draft, functionCall: { name: "ignore" } }],
    [{ text: draft }, { inlineData: { data: photoBase64 } }],
    [{ text: "not a Korean draft" }],
    [{ text: "가".repeat(4001) }],
  ];
  for (
    const patch of [
      { modelVersion: "gemini-synthetic-preview" },
      { modelVersion: "gemini-other" },
      { error: { message: transcript } },
      { promptFeedback: { safetyRatings: [{ blocked: true }] } },
      { candidates: [{ ...candidate, safetyRatings: [{ blocked: true }] }] },
      { candidates: [candidate, candidate] },
      {
        candidates: [{
          ...candidate,
          content: { ...candidate.content, role: "user" },
        }],
      },
      ...wrongParts.map((parts) => ({
        candidates: [{ ...candidate, content: { parts } }],
      })),
    ]
  ) {
    const f = new Fixture();
    f.provider = () =>
      Promise.resolve(Response.json({ candidates: [candidate], ...patch }));
    const response = await f.post(await f.input());
    equal(response.status, 502);
    equal(await response.json(), { error: "GENERATION_FAILED" });
    equal(f.actions, ["start", "check", "fail"]);
  }
});

Deno.test("the app acknowledges delivery without re-sending text or charging on generation", async () => {
  const f = new Fixture();
  const input = await f.input();
  const pending = await (await f.post(input)).json();
  equal(pending.remaining, 3);
  const ack = {
    action: "ack",
    requestId,
    deliveryId: pending.deliveryId,
    policyVersion: pending.policyVersion,
  };
  for (let retry = 0; retry < 2; retry++) {
    const result = await (await f.post(ack)).json();
    equal(result.monthlyLimit, 3);
    equal(result.remaining, 2);
    equal(result.requestId, requestId);
    assert(!("draft" in result) && !("deliveryId" in result));
  }
  equal(f.actions, ["start", "check", "deliver", "ack", "ack"]);
  assert(f.events.every((e) => e.p_attempt_id === pending.deliveryId));
  equal(f.calls.length, 1);
});

Deno.test("invalid receipts, extra input, and stale disclosures cannot trigger a charge", async () => {
  const f = new Fixture();
  const { policyVersion } = await f.input();
  const ack = {
    action: "ack",
    requestId,
    policyVersion,
    deliveryId: crypto.randomUUID(),
  };
  for (
    const patch of [
      { deliveryId: null },
      { deliveryId: "wrong" },
      { requestId: "" },
      { draft },
      { photoBase64 },
    ]
  ) equal((await f.post({ ...ack, ...patch })).status, 400);
  equal((await f.post({ ...ack, policyVersion: "old" })).status, 403);
  equal(f.actions, []);
  f.rpcCode = () => "CANCELLED";
  equal((await f.post(ack)).status, 409);
  equal(f.actions, ["ack"]);
  equal(f.calls.length, 0);
});

Deno.test("revoked consent, denied roles, duplicates, and limits block all provider traffic", async () => {
  for (
    const [code, status] of Object.entries({
      CONSENT_REQUIRED: 403,
      FORBIDDEN: 403,
      ALREADY_COMPLETED: 409,
      IN_PROGRESS: 409,
      CANCELLED: 409,
      LIMIT_REACHED: 429,
      UNAVAILABLE: 503,
    })
  ) {
    const f = new Fixture();
    f.rpcCode = () => code;
    const response = await f.post(await f.input());
    equal(response.status, status);
    const data = await response.json();
    equal(data.error, code);
    if (code === "LIMIT_REACHED") {
      equal(data.monthlyLimit, 3);
      equal(data.remaining, 0);
      equal(data.resetAt, resetAt);
    }
    equal(f.calls.length, 0);
    equal(f.actions, ["start"]);
  }
});

Deno.test("partial, blocked, empty or failed generations release the lease with no raw error", async () => {
  for (
    const respond of [
      () => new Response(transcript, { status: 502 }),
      () => Response.json({ promptFeedback: { blockReason: "SAFETY" } }),
      () =>
        Response.json({
          candidates: [{
            finishReason: "MAX_TOKENS",
            content: { parts: [{ text: draft }] },
          }],
        }),
      () =>
        Response.json({
          candidates: [{
            finishReason: "STOP",
            content: { parts: [{ text: " " }] },
          }],
        }),
      () => {
        throw new Error(transcript);
      },
    ]
  ) {
    const f = new Fixture();
    f.provider = () => Promise.resolve(respond());
    const response = await f.post(await f.input());
    equal(response.status, 502);
    equal(await response.json(), { error: "GENERATION_FAILED" });
    equal(f.actions, ["start", "check", "fail"]);
  }
});

function waitUntilAborted(init: RequestInit): Promise<Response> {
  return new Promise((_, reject) => {
    const signal = init.signal;
    assert(signal);
    signal.throwIfAborted();
    signal.addEventListener("abort", () => reject(signal.reason), {
      once: true,
    });
  });
}

Deno.test("timeout and client cancellation abort upstream requests without charging", async () => {
  for (const cancel of [false, true]) {
    const f = new Fixture();
    const client = new AbortController();
    f.provider = (init) => {
      const waiting = waitUntilAborted(init);
      if (cancel) client.abort();
      return waiting;
    };
    const response = await f.post(await f.input(), {
      signal: client.signal,
      timeout: 20,
    });
    equal(response.status, cancel ? 409 : 504);
    equal(await response.json(), { error: cancel ? "CANCELLED" : "TIMEOUT" });
    equal(f.actions, ["start", "check", "fail"]);
  }
});

Deno.test("cross-worker cancellation interrupts generation, late revocation discards output", async () => {
  const f = new Fixture();
  f.provider = waitUntilAborted;
  f.rpcCode = (action) =>
    action === "check" && f.calls.length > 0 ? "CANCELLED" : "OK";
  const response = await f.post(await f.input(), { poll: 5, timeout: 500 });
  equal(await response.json(), { error: "CANCELLED" });
  equal(f.actions, ["start", "check", "check", "fail"]);

  const late = new Fixture();
  late.rpcCode = (action) => action === "deliver" ? "FORBIDDEN" : "OK";
  const denied = await late.post(await late.input());
  equal(await denied.json(), { error: "FORBIDDEN" });
  equal(late.actions, ["start", "check", "deliver", "fail"]);
});

Deno.test("consent flags are checked before, during, and after the provider request", async () => {
  for (const step of ["start", "check", "in-flight", "deliver"]) {
    const f = new Fixture();
    f.consented = (action) =>
      step === "in-flight"
        ? action !== "check" || f.calls.length === 0
        : action !== step;
    if (step === "in-flight") f.provider = waitUntilAborted;
    const response = await f.post(await f.input(), { poll: 5, timeout: 500 });
    equal(response.status, 403);
    equal(await response.json(), { error: "CONSENT_REQUIRED" });
    equal(f.calls.length, step === "start" || step === "check" ? 0 : 1);
    equal(f.actions.at(-1), "fail");
    assert(!f.actions.includes("ack"));
  }
});

Deno.test("cancel and report use only request identity and a closed reason list", async () => {
  const f = new Fixture();
  equal((await f.post({ action: "cancel", requestId })).status, 200);
  equal(
    (await f.post({ action: "report", requestId, reason: "privacy" })).status,
    200,
  );
  equal(
    (await f.post({ action: "report", requestId, reason: transcript })).status,
    400,
  );
  equal(
    (await f.post({ action: "report", requestId, reason: "other", draft }))
      .status,
    400,
  );
  equal(f.actions, ["cancel", "report"]);
  equal(f.events[1].p_reason, "privacy");
  equal(f.calls.length, 0);
});
