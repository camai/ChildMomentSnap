import { cleanup } from "./cleanup.ts";

const workerSecret = "local-test-".repeat(4);
const config = {
  url: "http://127.0.0.1:54321",
  apiKey: "sb_secret_test",
  workerSecret,
};
const id = "fa116000-aaaa-4000-b000-000000000001";
const other = "fa116000-aaaa-4000-b000-000000000002";
const photo = [id, id, id, id, "photo.jpg"].join("/");

function run(secret = workerSecret, method = "POST"): Request {
  return new Request("https://example.invalid/", {
    method,
    headers: { Authorization: `Bearer ${secret}` },
    body: method === "POST" ? JSON.stringify({ user_id: other }) : undefined,
  });
}

function check(ok: boolean) {
  if (!ok) throw new Error("assertion failed");
}

Deno.test("missing, short or mismatched cleanup credentials make zero requests", async () => {
  let called = false;
  const send = () => {
    called = true;
    throw new Error("unexpected call");
  };
  check(
    (await cleanup(run(), { ...config, workerSecret: undefined }, send))
      .status === 503,
  );
  check(
    (await cleanup(run("x"), { ...config, workerSecret: "x" }, send)).status ===
      503,
  );
  check((await cleanup(run(config.apiKey), config, send)).status === 401);
  check((await cleanup(run(workerSecret, "GET"), config, send)).status === 405);
  check(
    (await cleanup(run(), { ...config, url: "http://example.invalid" }, send))
      .status === 503,
  );
  check(!called);
});

Deno.test("only server queues select paths and accounts, bytes before Auth", async () => {
  const calls: string[] = [];
  const result = await cleanup(run(), config, (url, options) => {
    const headers = new Headers(options.headers);
    check(
      headers.get("apikey") === config.apiKey && !headers.has("authorization"),
    );
    check(options.redirect === "error");
    calls.push(`${options.method} ${new URL(url).pathname}`);
    if (calls.length === 1) return Promise.resolve(Response.json([photo]));
    if (calls.length === 2) {
      check(options.body === JSON.stringify({ prefixes: [photo] }));
      return Promise.resolve(Response.json({}));
    }
    if (calls.length === 3) return Promise.resolve(Response.json([id]));
    check(options.body === JSON.stringify({ should_soft_delete: false }));
    return Promise.resolve(Response.json({}));
  });
  check(result.status === 200);
  check(
    calls.join("|") === [
      "POST /rest/v1/rpc/family_pending_photos",
      "DELETE /storage/v1/object/family-photos",
      "POST /rest/v1/rpc/family_pending_accounts",
      `DELETE /auth/v1/admin/users/${id}`,
    ].join("|"),
  );
  const summary = await result.text();
  check(!summary.includes(id) && !summary.includes(workerSecret));
});

Deno.test("malformed paths or IDs cannot reach a DELETE endpoint", async () => {
  for (const queue of [[["../x"]], [[], ["../x"]]]) {
    let deletes = 0;
    const response = await cleanup(run(), config, (_, options) => {
      if (options.method === "DELETE") deletes++;
      return Promise.resolve(Response.json(queue.shift()));
    });
    check(response.status === 503 && deletes === 0);
  }
});

Deno.test("failed Storage call stops the batch without leaking server errors", async () => {
  let count = 0;
  const response = await cleanup(run(), config, () =>
    Promise.resolve(
      ++count === 1
        ? Response.json([photo])
        : new Response(photo, { status: 503 }),
    ));
  check(
    count === 2 && response.status === 503 &&
      !(await response.text()).includes(photo),
  );
});

Deno.test("failed account remains pending, other account can finish", async () => {
  const legacy = { ...config, apiKey: "legacy-test" };
  const response = await cleanup(run(), legacy, (url, options) => {
    check(
      new Headers(options.headers).get("authorization") ===
        "Bearer legacy-test",
    );
    if (url.endsWith("pending_photos")) {
      return Promise.resolve(Response.json([]));
    }
    if (url.endsWith("pending_accounts")) {
      return Promise.resolve(Response.json([id, other]));
    }
    return Promise.resolve(
      new Response(null, { status: url.endsWith(id) ? 409 : 200 }),
    );
  });
  check(response.status === 503);
  const counts = await response.json();
  check(counts.accountsDeleted === 1 && counts.accountsPending === 1);
});
