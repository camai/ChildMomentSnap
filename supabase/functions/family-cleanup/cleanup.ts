import { timingSafeEqual } from "node:crypto";

type Fetcher = (url: string, options: RequestInit) => Promise<Response>;
type Config = {
  url?: string;
  apiKey?: string;
  workerSecret?: string;
};

const uuid = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
const photoPath = new RegExp(`^(?:${uuid}/){4}(?:photo|thumb)\\.jpg$`);
const accountId = new RegExp(`^${uuid}$`);

function reply(status: number, counts?: Record<string, number>): Response {
  return Response.json(counts ?? { ok: false }, {
    status,
    headers: { "Cache-Control": "no-store" },
  });
}

function authorized(request: Request, secret: string): boolean {
  const utf8 = new TextEncoder();
  const actual = utf8.encode(request.headers.get("Authorization") ?? "");
  const expected = utf8.encode(`Bearer ${secret}`);
  return actual.length === expected.length && timingSafeEqual(actual, expected);
}

/**
 * The caller authorizes a bounded drain, never a particular deletion. IDs and
 * paths come exclusively from the database queues. A failure remains retryable.
 */
export async function cleanup(
  request: Request,
  config: Config,
  send: Fetcher = fetch,
): Promise<Response> {
  const { url, apiKey, workerSecret } = config;
  if (request.method !== "POST") return reply(405);
  if (!workerSecret || workerSecret.length < 32 || workerSecret === apiKey) {
    return reply(503);
  }
  if (!authorized(request, workerSecret)) return reply(401);
  if (!url || !apiKey) return reply(503);
  try {
    const base = new URL(url);
    if (
      base.protocol !== "https:" &&
      !(base.protocol === "http:" &&
        ["localhost", "127.0.0.1", "[::1]", "kong"].includes(base.hostname))
    ) {
      return reply(503);
    }
    const headers = new Headers({
      apikey: apiKey,
      "Content-Type": "application/json",
    });
    if (!apiKey.startsWith("sb_secret_")) {
      headers.set("Authorization", `Bearer ${apiKey}`);
    }
    const deadline = AbortSignal.timeout(45_000);

    const call = async (
      endpoint: string,
      method: string,
      data: object,
    ): Promise<Response> => {
      const response = await send(new URL(endpoint, base).href, {
        headers,
        method,
        body: JSON.stringify(data),
        redirect: "error",
        signal: deadline,
      });
      if (!response.ok) {
        await response.body?.cancel();
        throw new Error("cleanup_failed");
      }
      return response;
    };

    const pending = async (
      rpc: string,
      pattern: RegExp,
      limit: number,
    ): Promise<string[]> => {
      const response = await call(`/rest/v1/rpc/${rpc}`, "POST", {
        p_limit: limit,
      });
      const items = await response.json();
      if (
        !Array.isArray(items) || items.length > limit ||
        !items.every((item) => typeof item === "string" && pattern.test(item))
      ) {
        throw new Error("invalid_queue");
      }
      return items;
    };

    const paths = await pending("family_pending_photos", photoPath, 100);
    if (paths.length) {
      const removed = await call("/storage/v1/object/family-photos", "DELETE", {
        prefixes: paths,
      });
      await removed.body?.cancel();
    }
    // Re-read only after Storage has acknowledged the delete. Users with any
    // remaining object in this bucket stay queued for the next call.
    const accounts = await pending("family_pending_accounts", accountId, 10);
    let deleted = 0;
    for (const id of accounts) {
      try {
        const result = await call(`/auth/v1/admin/users/${id}`, "DELETE", {
          should_soft_delete: false,
        });
        await result.body?.cancel();
        deleted++;
      } catch {
        // Continue with independent requests. Never return IDs or service errors.
      }
    }
    return reply(deleted === accounts.length ? 200 : 503, {
      photosSubmitted: paths.length,
      accountsDeleted: deleted,
      accountsPending: accounts.length - deleted,
    });
  } catch {
    return reply(503);
  }
}
