// Disposable, migrated Supabase only. Requires --isolated-disposable and the
// local CLI's status JSON file. Never run this script against a shared stack.
import { cleanup } from "../functions/family-cleanup/cleanup.ts";

const accountQueue = "/rest/v1/rpc/family_pending_accounts";
const photoQueue = "/rest/v1/rpc/family_pending_photos";
const accounts = "/auth/v1/admin/users";
const storage = "/storage/v1/object/family-photos";
const bucket = "/storage/v1/object/authenticated/family-photos/";
const signIn = "/auth/v1/token?grant_type=password";
const idPattern = /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/;
const jpeg = Uint8Array.from(
  atob(
    "/9j/4AAQSkZJRgABAgAAAQABAAD//gAPTGF2YzYzLjEuMTAyAP/bAEMACAQEBAQEBQUFBQUFBgYGBgYGBgYGBgYGBg" +
      "cHBwgICAcHBwYGBwcICAgICQkJCAgICAkJCgoKDAwLCw4ODhERFP/EAEwAAQEAAAAAAAAAAAAAAAAAAAAHAQEBAAAA" +
      "AAAAAAAAAAAAAAACBRABAAAAAAAAAAAAAAAAAAAAABEBAAAAAAAAAAAAAAAAAAAAAP/AABEIAAgACAMBIgACEQADEQ" +
      "D/2gAMAwEAAhEDEQA/AK4ASK//2Q==",
  ),
  (ch) => ch.charCodeAt(0),
);

type Fixture = {
  id: string;
  token: string;
  credentials: { email: string; password: string };
  photos: string[];
};
type Auth = "service" | "public" | Fixture;

let phase = "isolated loopback settings";
let failure: string | undefined;

function ensure(ok: unknown, reason: string): asserts ok {
  if (ok) return;
  failure = reason;
  throw new Error("fixture assertion");
}

function matches(actual: unknown, expected: string[]): boolean {
  return Array.isArray(actual) && actual.length === expected.length &&
    new Set(actual).size === expected.length &&
    expected.every((value) => actual.includes(value));
}

async function run() {
  ensure(
    Deno.args.length === 2 && Deno.args[0] === "--isolated-disposable",
    "Expected --isolated-disposable and a local status JSON file",
  );
  const settings = JSON.parse(await Deno.readTextFile(Deno.args[1]));
  const origin = settings.API_URL?.replace(/\/$/, "");
  ensure(
    /^http:\/\/127\.0\.0\.1:[1-9][0-9]{3,4}$/.test(origin) &&
      new URL(origin).origin === origin && Number(new URL(origin).port) >= 1024,
    "Only http://127.0.0.1 on an explicit nonprivileged port is allowed",
  );
  ensure(
    /^sb_publishable_[a-zA-Z0-9_-]+$/.test(settings.PUBLISHABLE_KEY) &&
      /^sb_secret_[a-zA-Z0-9_-]+$/.test(settings.SECRET_KEY),
    "Expected local Supabase keys",
  );
  const workerSecret = crypto.randomUUID() + crypto.randomUUID();
  const created = new Set<Fixture>();

  async function request(
    path: string,
    auth: Auth,
    data?: object,
    statuses = [200, 201],
  ) {
    const headers = new Headers({
      apikey: auth === "service"
        ? settings.SECRET_KEY
        : settings.PUBLISHABLE_KEY,
    });
    if (typeof auth === "object") {
      headers.set("Authorization", "Bearer " + auth.token);
    }
    if (data === jpeg) {
      headers.set("Content-Type", "image/jpeg");
      headers.set("x-upsert", "false");
    } else if (data) {
      headers.set("Content-Type", "application/json");
    }
    const url = new URL(path, origin);
    ensure(url.origin === origin, "Unexpected request origin");
    const response = await fetch(url, {
      method: data === undefined ? "GET" : "POST",
      headers,
      body: data === jpeg ? jpeg : JSON.stringify(data),
      redirect: "error",
      signal: AbortSignal.timeout(12_000),
    });
    ensure(
      statuses.includes(response.status),
      "Unexpected HTTP " + response.status,
    );
    if (!response.ok) {
      await response.body?.cancel();
      return;
    }
    if (path.startsWith(bucket)) {
      const bytes = new Uint8Array(await response.arrayBuffer());
      ensure(
        bytes.length === jpeg.length && bytes.every((v, i) => v === jpeg[i]),
        "Unexpected photo",
      );
      return;
    }
    return await response.json();
  }

  function rpc(
    user: Fixture,
    name: string,
    args: object = {},
    statuses?: number[],
  ) {
    return request("/rest/v1/rpc/family_" + name, user, args, statuses);
  }

  async function checkUsers(expected: Fixture[]) {
    const result = await request(accounts + "?page=1&per_page=10", "service");
    ensure(
      matches(
        result.users.map((user: { id: string }) => user.id),
        expected.map((u) => u.id),
      ),
      "Unexpected Auth users; only an empty disposable stack is supported",
    );
  }

  async function checkEmpty() {
    await checkUsers([]);
    const files = await request(
      "/storage/v1/object/list/family-photos",
      "service",
      { prefix: "", limit: 1 },
    );
    ensure(matches(files, []), "Expected an empty family-photos bucket");
    ensure(
      matches(await request(accountQueue, "service", {}), []),
      "Pending account remains",
    );
    ensure(
      matches(await request(photoQueue, "service", {}), []),
      "Pending photo remains",
    );
  }

  async function createUser() {
    const credentials = {
      email: "cleanup-" + crypto.randomUUID() + "@example.com",
      password: crypto.randomUUID(),
    };
    const user = await request(accounts, "service", {
      ...credentials,
      email_confirm: true,
    });
    ensure(
      idPattern.test(user.id) && user.email === credentials.email,
      "Unexpected created user",
    );
    const login = await request(signIn, "public", credentials);
    ensure(
      login.user.id === user.id && login.access_token,
      "Login did not match fixture",
    );
    const fixture: Fixture = {
      id: user.id,
      token: login.access_token,
      credentials,
      photos: [],
    };
    created.add(fixture);
    await rpc(fixture, "register", {
      p_display_name: "테스트",
      p_adult: true,
      p_terms: true,
    });
    return fixture;
  }

  async function savePhoto(user: Fixture, family: string) {
    const state = await rpc(user, "state");
    ensure(
      created.has(user) && state.family_id === family && idPattern.test(family),
      "Unexpected family identity",
    );
    const entry = crypto.randomUUID();
    const mutation = crypto.randomUUID();
    const prefix = [family, user.id, entry, mutation].join("/");
    user.photos = [prefix + "/photo.jpg", prefix + "/thumb.jpg"];
    for (const path of user.photos) {
      await request(storage + "/" + path, user, jpeg);
    }
    const ack = await rpc(user, "save", {
      p_family_id: family,
      p_scope_version: state.scope_version,
      p_id: entry,
      p_request_id: mutation,
      p_revision: 0,
      p_recorded_on: "2024-02-29",
      p_created_at_millis: 1709193600000,
      p_content: "테스트",
      p_child_ids: [state.children[0].id],
      p_photo_path: user.photos[0],
      p_thumbnail_path: user.photos[1],
    });
    ensure(ack.id === entry && ack.revision === 1, "Diary not saved");
    for (const path of user.photos) await request(bucket + path, user);
  }

  // Call the real cleanup handler through a loopback-only HTTP listener. Its
  // fetch guard never fakes responses or filters queues. Abort on ANY target
  // outside this run, even if another client has queued work since preflight.
  async function drain(target?: Fixture) {
    const eligible = target ? [target.id] : [];
    const paths = target?.photos ?? [];
    ensure(
      !target || (created.has(target) && paths.length === 2),
      "Unknown cleanup target",
    );
    const calls: string[] = [];
    async function guardedFetch(url: string, options: RequestInit) {
      const route = new URL(url);
      ensure(
        route.origin === origin && route.href === origin + route.pathname &&
          options.redirect === "error",
        "Unsafe worker origin or redirect mode",
      );
      const path = route.pathname;
      if (
        options.method === "POST" &&
        (path === photoQueue || path === accountQueue)
      ) {
        const response = await fetch(url, options);
        ensure(
          response.ok &&
            matches(
              await response.clone().json(),
              path === photoQueue ? paths : eligible,
            ),
          "Queue does not match this fixture",
        );
        calls.push(path === photoQueue ? "photos" : "accounts");
        return response;
      }
      ensure(
        options.method === "DELETE" && target,
        "Unexpected worker mutation",
      );
      const body = JSON.parse(String(options.body));
      if (path === storage) {
        ensure(
          matches(body.prefixes, paths) && Object.keys(body).length === 1,
          "Unexpected Storage deletion target",
        );
        calls.push("storage");
      } else {
        ensure(
          path === accounts + "/" + target.id &&
            body.should_soft_delete === false,
          "Unexpected Auth deletion target",
        );
        calls.push("auth");
      }
      return await fetch(url, options);
    }
    const server = Deno.serve({
      hostname: "127.0.0.1",
      port: 0,
      onListen: () => {},
      onError: () => new Response(null, { status: 500 }),
    }, (request) =>
      cleanup(request, {
        url: origin,
        apiKey: settings.SECRET_KEY,
        workerSecret,
      }, guardedFetch));
    try {
      const endpoint = "http://127.0.0.1:" + server.addr.port +
        "/functions/v1/family-cleanup";
      const invoke = (secret: string) =>
        fetch(endpoint, {
          method: "POST",
          headers: { Authorization: "Bearer " + secret },
          redirect: "error",
          signal: AbortSignal.timeout(50_000),
        });
      const denied = await invoke(crypto.randomUUID());
      await denied.body?.cancel();
      ensure(
        denied.status === 401 && calls.length === 0,
        "Unauthorized worker invocation",
      );
      const response = await invoke(workerSecret);
      ensure(
        response.status === 200,
        failure ?? "Worker returned HTTP " + response.status,
      );
      const summary = await response.json();
      ensure(
        summary.photosSubmitted === paths.length &&
          summary.accountsDeleted === eligible.length &&
          summary.accountsPending === 0,
        "Unexpected worker summary",
      );
      ensure(
        calls.join(",") ===
          (target ? "photos,storage,accounts,auth" : "photos,accounts"),
        "Unexpected worker operation order",
      );
    } finally {
      await server.shutdown();
    }
  }

  async function deleteAndVerify(target: Fixture, close: boolean) {
    ensure(created.has(target), "Deletion outside test fixture");
    const before = await rpc(target, "state");
    ensure(
      before.user_id === target.id &&
        (close ? before.role === "admin" : before.family_id === null),
      "Unexpected account before deletion",
    );
    const payload = {
      p_family_id: before.family_id,
      p_scope_version: before.scope_version,
      p_confirm: true,
      p_close: close,
    };
    if (close) {
      await rpc(target, "delete_account", { ...payload, p_close: false }, [
        400,
      ]);
    }
    const receipt = await rpc(target, "delete_account", payload);
    ensure(receipt.status === "requested", "Missing deletion request receipt");
    await rpc(target, "state", {}, [401, 403]);
    for (const path of target.photos) {
      await request(bucket + path, target, undefined, [400, 401, 403, 404]);
      // The bytes still exist for the service. A policy denial alone is not deletion.
      await request(bucket + path, "service");
    }
    ensure(
      matches(await request(photoQueue, "service", {}), target.photos),
      "Missing photo queue",
    );
    ensure(
      matches(await request(accountQueue, "service", {}), []),
      "Auth deletion before Storage",
    );
    await checkUsers([...created]);
    await drain(target);
    created.delete(target);
    await checkUsers([...created]);
    await request(accounts + "/" + target.id, "service", undefined, [404]);
    await request(signIn, "public", target.credentials, [400, 401]);
    for (const path of target.photos) {
      await request(bucket + path, "service", undefined, [400, 404]);
    }
    ensure(
      matches(await request(photoQueue, "service", {}), []),
      "Residual photo queue",
    );
    ensure(
      matches(await request(accountQueue, "service", {}), []),
      "Residual account queue",
    );
  }

  phase = "empty stack preflight";
  await checkEmpty();
  phase = "synthetic users and family";
  const owner = await createUser();
  const guardian = await createUser();
  await checkUsers([owner, guardian]);
  const initial = await rpc(owner, "create", { p_nicknames: ["연습"] });
  const family = initial.family_id;
  const invite = await rpc(owner, "invite", {
    p_family_id: family,
    p_scope_version: initial.scope_version,
    p_role: "guardian",
  });
  await rpc(guardian, "accept", { p_code: invite.code });
  await rpc(owner, "approve", {
    p_invite_id: invite.id,
    p_scope_version: (await rpc(owner, "state")).scope_version,
  });
  phase = "authenticated photos and thumbnails";
  await savePhoto(owner, family);
  await savePhoto(guardian, family);
  for (const path of guardian.photos) await request(bucket + path, owner);
  ensure(
    (await rpc(owner, "state")).diary_count === 2,
    "Expected two shared diaries",
  );
  console.log(
    "PASS two synthetic accounts, two diaries and four authenticated Storage objects",
  );

  phase = "guardian departure and account deletion";
  const member = await rpc(guardian, "state");
  const left = await rpc(guardian, "leave", {
    p_family_id: family,
    p_scope_version: member.scope_version,
    p_close: false,
  });
  ensure(left.family_id === null, "Guardian did not leave");
  for (const path of guardian.photos) {
    await request(bucket + path, owner, undefined, [400, 403, 404]);
  }
  await deleteAndVerify(guardian, false);
  ensure(
    (await rpc(owner, "state")).diary_count === 1,
    "Remaining owner's diary lost",
  );
  for (const path of owner.photos) await request(bucket + path, owner);
  console.log(
    "PASS departure revoked access, deleted two objects and one Auth user, owner preserved",
  );

  phase = "admin closure and account deletion";
  await deleteAndVerify(owner, true);
  console.log(
    "PASS admin closure required confirmation, deleted two objects and one Auth user",
  );
  phase = "empty retry and final counts";
  await drain();
  await checkEmpty();
  console.log(
    "PASS empty retry, zero Auth users, bucket objects and pending jobs",
  );
}

try {
  await run();
} catch {
  // Never print raw responses, stack traces, paths, tokens, passwords or identifiers.
  // Do not attempt an unrestricted cleanup if a fixture guard failed.
  console.error(
    "FAIL " + phase + ": " + (failure ?? "request failed") +
      ". Inspect the isolated stack.",
  );
  Deno.exitCode = 1;
}
