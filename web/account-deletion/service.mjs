const uuid = /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/i;
const loopback = /^http:\/\/(?:127\.0\.0\.1|localhost):[1-9][0-9]{0,4}$/;
const hosted = /^https:\/\/[a-z0-9-]+\.supabase\.co$/;
const roles = new Set(["admin", "guardian", "viewer"]);

export function supportLink(url, pageOrigin) {
  if (typeof url !== "string" || !url.startsWith("https://")) return null;
  try {
    const target = new URL(url);
    if (target.origin !== pageOrigin || target.username || target.password ||
        target.search || target.hash || target.href !== url) return null;
    return target.href;
  } catch {
    return null;
  }
}

export function settings(config, pageOrigin) {
  const { url, publishableKey } = config ?? {};
  if (config?.siteOrigin !== undefined && config.siteOrigin !== pageOrigin) return null;
  if (typeof url !== "string" || typeof publishableKey !== "string" ||
      !/^sb_publishable_[a-zA-Z0-9_-]+$/.test(publishableKey)) return null;
  const local = loopback.test(url);
  if (!(local || hosted.test(url))) return null;
  try {
    if (new URL(url).origin !== url || new URL(pageOrigin).origin !== pageOrigin) return null;
    if (!loopback.test(pageOrigin) && (local || !pageOrigin.startsWith("https://"))) return null;
    return Object.freeze({ url, publishableKey, local });
  } catch {
    return null;
  }
}

export class RequestFailure extends Error {}

function check(value, code = "invalid_state") {
  if (!value) throw new RequestFailure(code);
}

// Keep only the values needed for the confirmation. No child names, family
// members' names, diary text, credentials or raw email addresses in the view.
function snapshot(data, userId) {
  check(data?.user_id === userId);
  const { family_id, scope_version, role, members, children, diary_count } = data;
  check(Number.isSafeInteger(scope_version) && Number.isSafeInteger(diary_count) && diary_count >= 0);
  check(Array.isArray(members) && Array.isArray(children));
  if (family_id === null) {
    check(role === null && scope_version === 0 && members.length === 0 &&
      children.length === 0 && diary_count === 0);
  } else {
    check(uuid.test(family_id) && scope_version > 0 && roles.has(role));
    check(members.filter((m) => m.id === userId).length === 1 &&
      members.some((m) => m.id === userId && m.role === role));
    check(members.filter((m) => m.role === "admin").length === 1);
  }
  return Object.freeze({
    familyId: family_id,
    scope: scope_version,
    role,
    memberCount: members.length,
    childCount: children.length,
    diaryCount: diary_count,
    joining: data.join_status === "accepted",
    pendingTransfer: data.pending_transfer_to ?? null,
  });
}

function classifyFailure(route, status, data) {
  if (route === "auth/v1/token?grant_type=password") {
    if (status === 429) return "rate_limit";
    return [400, 401, 403, 422].includes(status) ? "credentials" : "unavailable";
  }
  if (data?.message === "scope_changed" || data?.message === "transfer_or_close_required") {
    return "scope_changed";
  }
  if (status === 401 || status === 403) return "access_denied";
  return "unavailable";
}

// One short-lived session, entirely in this tab. Only submit() can reach the
// destructive RPC, after the separate account and family confirmations.
export class DeletionFlow {
  #settings;
  #send;
  #phase = "login";
  #token;
  #userId;
  #scope;
  #generation = 0;
  #active;

  constructor(config, pageOrigin, send = (url, options) => fetch(url, options)) {
    this.#settings = settings(config, pageOrigin);
    this.#send = send;
  }

  get configured() { return this.#settings !== null; }
  get local() { return this.#settings?.local === true; }

  async #post(route, body, token, logout = false) {
    const controller = new AbortController();
    if (!logout) this.#active = controller;
    const timer = setTimeout(() => controller.abort(), 15_000);
    try {
      const headers = {
        "Content-Type": "application/json",
        apikey: this.#settings.publishableKey,
      };
      if (token) headers.Authorization = "Bearer " + token;
      const response = await this.#send(this.#settings.url + "/" + route, {
        method: "POST",
        headers,
        body: JSON.stringify(body),
        credentials: "omit",
        cache: "no-store",
        redirect: "error",
        referrerPolicy: "no-referrer",
        signal: controller.signal,
        keepalive: logout,
      });
      if (logout) return;
      const payload = await response.json().catch(() => null);
      check(!controller.signal.aborted, "unavailable");
      if (!response.ok) {
        throw new RequestFailure(classifyFailure(route, response.status, payload));
      }
      return payload;
    } catch (error) {
      if (error instanceof RequestFailure) throw error;
      throw new RequestFailure("unavailable");
    } finally {
      clearTimeout(timer);
      if (this.#active === controller) this.#active = undefined;
    }
  }

  cancel() {
    this.#generation++;
    this.#active?.abort();
    const token = this.#token;
    this.#token = this.#userId = this.#scope = undefined;
    this.#phase = "login";
    if (token) {
      // A cancellation here must never sign the person out on their phone.
      void this.#post("auth/v1/logout?scope=local", {}, token, true).catch(() => {});
    }
  }

  async #current(generation) {
    const data = await this.#post("rest/v1/rpc/family_state", {}, this.#token);
    check(generation === this.#generation, "cancelled");
    return snapshot(data, this.#userId);
  }

  async signIn(email, password) {
    check(this.configured, "unconfigured");
    check(this.#phase === "login", "busy");
    check(typeof email === "string" && email.trim().includes("@") &&
      typeof password === "string" && password.length > 0, "credentials");
    const generation = this.#generation;
    this.#phase = "authenticating";
    try {
      const result = await this.#post("auth/v1/token?grant_type=password", {
        email: email.trim(), password,
      });
      check(generation === this.#generation, "cancelled");
      check(typeof result?.access_token === "string" && result.access_token.length > 0, "credentials");
      this.#token = result.access_token;
      check(uuid.test(result.user?.id) &&
        result.user.email?.toLowerCase() === email.trim().toLowerCase(), "credentials");
      this.#userId = result.user.id;
      const scope = await this.#current(generation);
      check(generation === this.#generation, "cancelled");
      this.#scope = scope;
      this.#phase = "review";
      const [account, domain] = result.user.email.split("@");
      return Object.freeze({
        account: account.slice(0, 1) + "•••@" + domain,
        role: scope.role,
        members: scope.memberCount,
        children: scope.childCount,
        diaries: scope.diaryCount,
        joining: scope.joining,
        transferring: scope.pendingTransfer !== null,
      });
    } catch (error) {
      if (generation === this.#generation) this.cancel();
      throw error;
    }
  }

  review({ account, closeFamily }) {
    check(this.#phase === "review" && account === true &&
      closeFamily === (this.#scope.role === "admin"), "confirmation_required");
    this.#phase = "confirm";
  }

  back() {
    check(this.#phase === "confirm", "confirmation_required");
    this.#phase = "review";
  }

  async submit() {
    check(this.#phase === "confirm", "confirmation_required");
    this.#phase = "checking";
    const generation = this.#generation;
    let submitted = false;
    try {
      const expected = this.#scope;
      const current = await this.#current(generation);
      check(generation === this.#generation, "cancelled");
      check(Object.keys(expected).every((key) => current[key] === expected[key]), "scope_changed");
      submitted = true;
      const receipt = await this.#post("rest/v1/rpc/family_delete_account", {
        p_family_id: expected.familyId,
        p_scope_version: expected.scope,
        p_confirm: true,
        p_close: expected.role === "admin",
      }, this.#token);
      check(generation === this.#generation, "cancelled");
      check(receipt?.status === "requested", "uncertain");
    } catch (error) {
      if (submitted && error.message === "unavailable") throw new RequestFailure("uncertain");
      throw error;
    } finally {
      if (generation === this.#generation) this.cancel();
    }
  }
}
