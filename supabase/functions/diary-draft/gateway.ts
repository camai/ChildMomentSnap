import type { Policy, ReadEnv, Transport } from "./policy.ts";

export const errorStatus = {
  INVALID_REQUEST: 400,
  UNAUTHORIZED: 401,
  FORBIDDEN: 403,
  CONSENT_REQUIRED: 403,
  NOT_FOUND: 404,
  IN_PROGRESS: 409,
  ALREADY_COMPLETED: 409,
  CANCELLED: 409,
  LIMIT_REACHED: 429,
  GENERATION_FAILED: 502,
  UNAVAILABLE: 503,
  TIMEOUT: 504,
} as const;

export type ErrorCode = keyof typeof errorStatus;

export class Failure extends Error {
  constructor(
    readonly code: ErrorCode,
    readonly resetAt?: string,
    readonly monthlyLimit?: number,
  ) {
    super(code);
  }
}

export const isUuid = (value: unknown): value is string =>
  typeof value === "string" &&
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(value);

export interface Usage {
  enabled: boolean;
  consented: boolean;
  monthlyLimit: number | null;
  remaining: number;
  resetAt: string;
}

export type EventName =
  | "status"
  | "consent"
  | "revoke"
  | "start"
  | "check"
  | "deliver"
  | "ack"
  | "fail"
  | "cancel"
  | "report";

export type Event = (action: EventName, signal?: AbortSignal) => Promise<Usage>;

function key(env: ReadEnv, name: "PUBLISHABLE" | "SECRET") {
  const dictionary = env("SUPABASE_" + name + "_KEYS");
  const primary = dictionary ? JSON.parse(dictionary)?.default : undefined;
  const value = primary || env("SUPABASE_" + name + "_KEY") ||
    env(
      name === "PUBLISHABLE"
        ? "SUPABASE_ANON_KEY"
        : "SUPABASE_SERVICE_ROLE_KEY",
    );
  if (typeof value !== "string" || !value) throw new Failure("UNAVAILABLE");
  return value;
}

// Validate the actual access token with Auth. Never read a caller ID from the
// request body or trust the decoded payload of an unverified JWT.
export async function authenticate(
  request: Request,
  env: ReadEnv,
  send: Transport,
) {
  const bearer = request.headers.get("authorization");
  if (!bearer || !/^Bearer [^\s]+$/i.test(bearer)) {
    throw new Failure("UNAUTHORIZED");
  }
  const url = env("SUPABASE_URL")?.replace(/\/+$/, "");
  if (!url) throw new Failure("UNAVAILABLE");
  const result = await send(url + "/auth/v1/user", {
    method: "GET",
    redirect: "error",
    headers: { apikey: key(env, "PUBLISHABLE"), Authorization: bearer },
    signal: AbortSignal.timeout(4000),
  });
  if (!result.ok) {
    await result.body?.cancel();
    throw new Failure(
      [400, 401, 403].includes(result.status) ? "UNAUTHORIZED" : "UNAVAILABLE",
    );
  }
  const user = await result.json();
  if (!isUuid(user?.id) || user.is_anonymous === true) {
    throw new Failure("UNAUTHORIZED");
  }
  return { url, userId: user.id, secret: key(env, "SECRET") };
}

export function events(
  send: Transport,
  caller: Awaited<ReturnType<typeof authenticate>>,
  policy: Policy | null,
  requestId: string | null,
  reason: string | null,
  attemptId: string,
): Event {
  const headers: Record<string, string> = {
    "content-type": "application/json",
    apikey: caller.secret,
  };
  // Modern sb_secret keys are not JWTs. Legacy service-role keys are.
  if (!caller.secret.startsWith("sb_secret_")) {
    headers.Authorization = "Bearer " + caller.secret;
  }
  return async (action, signal) => {
    const timeout = AbortSignal.timeout(4000);
    const result = await send(caller.url + "/rest/v1/rpc/ai_draft_event", {
      method: "POST",
      redirect: "error",
      headers,
      signal: signal ? AbortSignal.any([timeout, signal]) : timeout,
      body: JSON.stringify({
        p_user_id: caller.userId,
        p_action: action,
        p_policy_version: policy?.version ?? null,
        p_monthly_limit: policy?.monthlyLimit ?? null,
        p_request_id: requestId,
        p_attempt_id: attemptId,
        p_reason: reason,
        p_cost: policy?.callCost ?? null,
        p_budget: policy?.budget ?? null,
        p_alert: policy?.alert ?? null,
      }),
    });
    if (!result.ok) {
      await result.body?.cancel();
      throw new Failure("UNAVAILABLE");
    }
    const status = await result.json();
    const { code, enabled, consented, remaining, resetAt } = status;
    if (code !== "OK") {
      if (typeof code !== "string" || !Object.hasOwn(errorStatus, code)) {
        throw new Failure("UNAVAILABLE");
      }
      throw new Failure(
        code as ErrorCode,
        typeof resetAt === "string" ? resetAt : undefined,
        code === "LIMIT_REACHED" ? policy?.monthlyLimit : undefined,
      );
    }
    if (
      typeof enabled !== "boolean" || typeof consented !== "boolean" ||
      !Number.isSafeInteger(remaining) || remaining < 0 ||
      (enabled && (!policy || remaining > policy.monthlyLimit)) ||
      typeof resetAt !== "string" || !Number.isFinite(Date.parse(resetAt))
    ) throw new Failure("UNAVAILABLE");
    // Only the server policy passed to this RPC can set the account's monthly allowance.
    const monthlyLimit = enabled && policy ? policy.monthlyLimit : null;
    return { enabled, consented, monthlyLimit, remaining, resetAt };
  };
}
