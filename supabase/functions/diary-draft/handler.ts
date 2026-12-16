import {
  authenticate,
  errorStatus,
  type Event,
  events,
  Failure,
  isUuid,
  type Usage,
} from "./gateway.ts";
import { sanitizedJpeg } from "./jpeg.ts";
import {
  type Policy,
  type ReadEnv,
  readPolicy,
  type Transport,
} from "./policy.ts";
import { generate } from "./provider.ts";

const fields = {
  status: [],
  consent: ["policyVersion"],
  revoke: [],
  generate: [
    "requestId",
    "policyVersion",
    "photoBase64",
    "transcript",
    "confirmed",
  ],
  ack: ["requestId", "deliveryId", "policyVersion"],
  cancel: ["requestId"],
  report: ["requestId", "reason"],
} as const;

function reply(body: Record<string, unknown>, status = 200) {
  return Response.json(body, {
    status,
    headers: { "cache-control": "no-store" },
  });
}

function reject(): never {
  throw new Failure("INVALID_REQUEST");
}

async function readBody(request: Request) {
  const limit = 2_840_000; // one 2 MiB JPEG in base64 plus text and JSON
  if (
    !request.body ||
    !/^application\/json(?:\s*;|$)/i.test(
      request.headers.get("content-type") ?? "",
    ) ||
    Number(request.headers.get("content-length")) > limit
  ) reject();
  const reader = request.body.getReader();
  const decoder = new TextDecoder("utf-8", { fatal: true });
  let bytes = 0;
  let text = "";
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      bytes += value.byteLength;
      if (bytes > limit) {
        await reader.cancel();
        reject();
      }
      text += decoder.decode(value, { stream: true });
    }
    const body: Record<string, unknown> = JSON.parse(text + decoder.decode());
    if (
      typeof body?.action !== "string" || !Object.hasOwn(fields, body.action)
    ) reject();
    const action = body.action as keyof typeof fields;
    const expected = fields[action];
    if (
      Object.keys(body).length !== expected.length + 1 ||
      expected.some((key) => !Object.hasOwn(body, key))
    ) reject();
    const requestId = body.requestId ?? null;
    if (
      (action === "generate" || action === "ack" || action === "cancel" ||
        action === "report") &&
      !isUuid(requestId)
    ) reject();
    if (action === "ack" && !isUuid(body.deliveryId)) reject();
    const reason = body.reason ?? null;
    if (
      action === "report" &&
      (typeof reason !== "string" ||
        !["inaccurate", "inappropriate", "privacy", "other"].includes(reason))
    ) reject();
    return {
      action,
      body,
      requestId: isUuid(requestId) ? requestId : null,
      reason: typeof reason === "string" ? reason : null,
    };
  } catch {
    reject();
  } finally {
    reader.releaseLock();
  }
}

interface Timing {
  deadlineMs: number;
  checkMs: number;
}

function requireConsent(usage: Usage) {
  if (!usage.enabled) throw new Failure("UNAVAILABLE");
  if (!usage.consented) throw new Failure("CONSENT_REQUIRED");
}

async function generateWithCancellation(
  policy: Policy,
  photo: string,
  transcript: string,
  send: Transport,
  event: Event,
  client: AbortSignal,
  timing: Timing,
): Promise<string> {
  const stop = new AbortController();
  const signal = AbortSignal.any([stop.signal, client]);
  const deadline = setTimeout(
    () => stop.abort(new Failure("TIMEOUT")),
    timing.deadlineMs,
  );
  let timer: ReturnType<typeof setTimeout>;
  // Revocation or a separate cancellation request may reach another worker.
  // Check shared state while Google is processing and recheck on completion.
  const check = async () => {
    try {
      requireConsent(await event("check", signal));
      if (!signal.aborted) timer = setTimeout(check, timing.checkMs);
    } catch (error) {
      stop.abort(error instanceof Failure ? error : new Failure("UNAVAILABLE"));
    }
  };
  timer = setTimeout(check, timing.checkMs);
  try {
    signal.throwIfAborted();
    const result = await generate(send, policy, photo, transcript, signal);
    signal.throwIfAborted();
    if (!result) throw new Failure("GENERATION_FAILED");
    return result.draft;
  } catch {
    if (client.aborted) throw new Failure("CANCELLED");
    if (stop.signal.reason instanceof Failure) throw stop.signal.reason;
    throw new Failure("GENERATION_FAILED");
  } finally {
    clearTimeout(timer);
    clearTimeout(deadline);
    stop.abort();
  }
}

export function createHandler(
  env: ReadEnv,
  send: Transport,
  timing: Timing = { deadlineMs: 10_000, checkMs: 750 },
) {
  return async (request: Request): Promise<Response> => {
    try {
      if (request.method !== "POST") reject();
      const caller = await authenticate(request, env, send);
      const { action, body, requestId, reason } = await readBody(request);
      const policy = await readPolicy(env);
      const attemptId = isUuid(body.deliveryId)
        ? body.deliveryId
        : crypto.randomUUID();
      const event = events(send, caller, policy, requestId, reason, attemptId);
      if (action === "consent" || action === "generate" || action === "ack") {
        if (!policy) throw new Failure("UNAVAILABLE");
        if (body.policyVersion !== policy.version) {
          throw new Failure("CONSENT_REQUIRED");
        }
      }
      const metadata = requestId ? { requestId } : {};
      if (action !== "generate") {
        if (action === "ack" && request.signal.aborted) {
          throw new Failure("CANCELLED");
        }
        const usage = await event(action);
        const active = usage.enabled ? policy : null;
        return reply({
          ...usage,
          ...metadata,
          policyVersion: active?.version ?? null,
          notice: active?.notice ?? null,
        });
      }

      if (!policy) throw new Failure("UNAVAILABLE");
      const transcript = body.transcript;
      if (
        body.confirmed !== true || typeof transcript !== "string" ||
        !transcript.trim() ||
        transcript.length > 4000 || Array.from(transcript).length > 2000
      ) reject();
      const photo = sanitizedJpeg(body.photoBase64);
      if (!photo) reject();
      if (request.signal.aborted) throw new Failure("CANCELLED");

      const reservation = await event("start");
      try {
        requireConsent(reservation);
        requireConsent(await event("check"));
        const draft = await generateWithCancellation(
          policy,
          photo,
          transcript,
          send,
          event,
          request.signal,
          timing,
        );
        if (request.signal.aborted) throw new Failure("CANCELLED");
        // The receipt is the last response field. Only a validated ACK from
        // the receiving app accounts for a successful generation.
        const usage = await event("deliver");
        requireConsent(usage);
        if (request.signal.aborted) throw new Failure("CANCELLED");
        return reply({
          ...usage,
          ...metadata,
          policyVersion: policy.version,
          notice: policy.notice,
          draft,
          deliveryId: attemptId,
        });
      } catch (error) {
        // Lost connectivity cannot permanently reserve a slot. SQL expires the lease too.
        await event("fail").catch(() => {});
        throw error;
      }
    } catch (error) {
      // Never echo or log a provider error, request body, token or generated text.
      const issue = error instanceof Failure
        ? error
        : new Failure("UNAVAILABLE");
      return reply({
        error: issue.code,
        ...(issue.code === "LIMIT_REACHED"
          ? {
            monthlyLimit: issue.monthlyLimit,
            remaining: 0,
            resetAt: issue.resetAt,
          }
          : {}),
      }, errorStatus[issue.code]);
    }
  };
}
