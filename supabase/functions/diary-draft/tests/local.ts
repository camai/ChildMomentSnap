// Run against an isolated, migrated local Supabase stack. The Deno network
// permission for this script should be restricted to 127.0.0.1.
import { createHandler } from "../handler.ts";
import { fixturePolicy } from "./policy_fixture.ts";
import { syntheticJpeg } from "./synthetic_photo.ts";
import { sanitizedJpeg } from "../jpeg.ts";
import type { Transport } from "../policy.ts";

function ensure(value: unknown, message: string): asserts value {
  if (!value) throw new Error(message);
}

const settings = JSON.parse(await Deno.readTextFile(Deno.args[0]));
const api = new URL(settings.API_URL);
ensure(
  api.protocol === "http:" && api.hostname === "127.0.0.1",
  "Use only a local Supabase stack",
);
const env = fixturePolicy(api, settings);

let calls = 0;
let mode: "fail" | "wait" | "success" = "fail";
const inFlight = Promise.withResolvers<void>();
const transport: Transport = async (url, init) => {
  if (new URL(url).origin === api.origin) return await fetch(url, init);
  ensure(
    url ===
      "https://generativelanguage.googleapis.com/v1beta/models/gemini-synthetic:generateContent",
    "Unexpected host",
  );
  // Never fetch this destination, even if the machine has network access.
  calls++;
  if (mode === "fail") return new Response(null, { status: 503 });
  if (mode === "wait") {
    inFlight.resolve();
    return await new Promise<Response>((_, reject) => {
      const signal = init.signal;
      ensure(signal, "Missing abort signal");
      signal.throwIfAborted();
      signal.addEventListener("abort", () => reject(signal.reason), {
        once: true,
      });
    });
  }
  return Response.json({
    candidates: [{
      finishReason: "STOP",
      content: { parts: [{ text: "연습용 초안" }] },
    }],
  });
};
const server = Deno.serve(
  { hostname: "127.0.0.1", port: 0, onListen: () => {} },
  createHandler((key) => env[key], transport, {
    checkMs: 60,
    deadlineMs: 5000,
  }),
);
const endpoint = "http://127.0.0.1:" + server.addr.port +
  "/functions/v1/diary-draft";

let token = "";
async function request(
  url: string,
  data: unknown,
  expected: number[],
  role: "admin" | "public" | "user" = "user",
  method = "POST",
) {
  const headers = new Headers({
    apikey: role === "admin" ? settings.SECRET_KEY : settings.PUBLISHABLE_KEY,
    "content-type": "application/json",
  });
  if (role === "user") headers.set("authorization", "Bearer " + token);
  const response = await fetch(url, {
    method,
    headers,
    redirect: "error",
    signal: AbortSignal.timeout(10000),
    body: data === undefined ? undefined : JSON.stringify(data),
  });
  const raw = await response.text();
  ensure(
    expected.includes(response.status),
    "Unexpected HTTP " + response.status + " for " +
      new URL(url).pathname.split("/")[1],
  );
  return raw ? JSON.parse(raw) : {};
}

function send(data: unknown, status = 200) {
  return request(endpoint, data, [status]);
}

const credentials = {
  email: "draft-" + crypto.randomUUID() + "@example.com",
  password: crypto.randomUUID(),
};
let id: string | undefined;
try {
  await request(endpoint, { action: "status" }, [401], "public");
  const account = await request(
    api.origin + "/auth/v1/admin/users",
    { ...credentials, email_confirm: true },
    [200, 201],
    "admin",
  );
  id = account.id;
  ensure(id, "Missing test account");
  const session = await request(
    api.origin + "/auth/v1/token?grant_type=password",
    credentials,
    [200],
    "public",
  );
  token = session.access_token;
  await send({ action: "status" }, 403);
  await request(api.origin + "/rest/v1/rpc/family_register", {
    p_display_name: "테스트 보호자",
    p_adult: true,
    p_terms: true,
  }, [200]);
  await request(api.origin + "/rest/v1/rpc/ai_draft_event", {
    p_user_id: id,
    p_action: "consent",
    p_policy_version: "forged",
    p_monthly_limit: 100,
    p_request_id: null,
    p_attempt_id: null,
    p_reason: null,
    p_cost: 1,
    p_budget: 2,
    p_alert: 1,
  }, [401, 403, 404]);

  const current = await send({ action: "status" });
  const { policyVersion } = current;
  ensure(
    policyVersion && !current.consented && current.monthlyLimit === 1 &&
      current.remaining === 1,
    "Initial consent state",
  );
  const job = {
    action: "generate",
    requestId: crypto.randomUUID(),
    policyVersion,
    confirmed: true,
    transcript: "테스트로 확인한 문장",
    photoBase64: syntheticJpeg,
  };
  ensure(sanitizedJpeg(job.photoBase64), "Invalid JPEG fixture");
  await send(job, 403);
  ensure(!calls, "No dispatch before consent");
  await send({ action: "consent", policyVersion });
  await send(job, 502);
  ensure(
    (await send({ action: "status" })).remaining === 1,
    "Failed attempt spent quota",
  );
  console.log(
    "PASS Local Auth, adult registration, server-only RPC, consent and failed requests",
  );

  mode = "wait";
  const active = { ...job, requestId: crypto.randomUUID() };
  const pending = send(active, 409);
  await Promise.race([
    inFlight.promise,
    pending.then(() => {
      throw new Error("No in-flight job");
    }),
  ]);
  ensure(
    (await send(active, 409)).error === "IN_PROGRESS",
    "Duplicate was not blocked",
  );
  await send({ action: "cancel", requestId: active.requestId });
  ensure(
    (await pending).error === "CANCELLED",
    "In-flight cancellation did not reach provider",
  );
  ensure(
    (await send({ action: "status" })).remaining === 1,
    "Cancellation spent quota",
  );
  console.log(
    "PASS Overlapping HTTP requests, cancellation and unchanged quota",
  );

  mode = "success";
  const discarded = await send({ ...job, requestId: crypto.randomUUID() });
  await send({ action: "cancel", requestId: discarded.requestId });
  const expired = await send({
    action: "ack",
    policyVersion,
    requestId: discarded.requestId,
    deliveryId: discarded.deliveryId,
  }, 409);
  ensure(expired.error === "CANCELLED", "Cancelled result was charged");
  const result = await send(job);
  ensure(
    result.draft === "연습용 초안" && result.remaining === 1 &&
      result.deliveryId,
    "A result was charged before acknowledgement",
  );
  ensure(
    (await send(job, 409)).error === "IN_PROGRESS",
    "Retry resent unacknowledged input",
  );
  const ack = {
    action: "ack",
    requestId: job.requestId,
    deliveryId: result.deliveryId,
    policyVersion,
  };
  await send({ ...ack, deliveryId: crypto.randomUUID() }, 409);
  ensure(
    (await send({ action: "status" })).remaining === 1,
    "Wrong receipt spent quota",
  );
  const acknowledgements = await Promise.all([send(ack), send(ack)]);
  ensure(
    acknowledgements.every((value) =>
      value.monthlyLimit === 1 && value.remaining === 0 && !value.draft
    ),
    "Repeated acknowledgement did not charge exactly once",
  );
  console.log(
    "PASS Cancellable delivery, shared receipt across app retries and one charge",
  );
  ensure(
    (await send(job, 409)).error === "ALREADY_COMPLETED",
    "Completed UUID was repeated",
  );
  const limited = await send({ ...job, requestId: crypto.randomUUID() }, 429);
  ensure(
    limited.monthlyLimit === 1 && limited.remaining === 0 &&
      limited.resetAt === current.resetAt,
    "Wrong next reset",
  );
  const pendingReports = api.origin + "/rest/v1/rpc/ai_pending_reports";
  const reviewed = api.origin + "/rest/v1/rpc/ai_reviewed";
  ensure(
    (await request(pendingReports, {}, [200], "admin")).length === 0,
    "An isolated test stack without existing reports is required",
  );
  await send({ action: "report", requestId: job.requestId, reason: "privacy" });
  const reports = await request(pendingReports, {}, [200], "admin");
  ensure(
    reports.length === 1 && reports[0].reason === "privacy" &&
      reports[0].report_id !== job.requestId &&
      Object.keys(reports[0]).sort().join(",") ===
        "reason,report_id,reported_at",
    "The operator must see only the report number, category and time",
  );
  const resolution = { p_report_id: reports[0].report_id };
  for (const role of ["public", "user"] as const) {
    await request(pendingReports, {}, [401, 403, 404], role);
    await request(reviewed, resolution, [401, 403, 404], role);
  }
  ensure(
    (await request(pendingReports, {}, [200], "admin")).length === 1,
    "A client resolved its own report",
  );
  await request(reviewed, resolution, [204], "admin");
  ensure(
    (await request(pendingReports, {}, [200], "admin")).length === 0,
    "The reviewed report remains pending",
  );
  console.log("PASS Operator-only report listing and resolution");
  await send({ action: "revoke" });
  ensure(
    !(await send({ action: "status" })).consented,
    "Consent was not revoked",
  );
  ensure(Number(calls) === 4, "Unwanted dispatches");
  console.log(
    "PASS Retry, monthly quota, idempotency, reporting and withdrawal with mock provider",
  );
} finally {
  await server.shutdown();
  if (id) {
    await request(
      api.origin + "/auth/v1/admin/users/" + id,
      undefined,
      [200, 204],
      "admin",
      "DELETE",
    );
  }
}
