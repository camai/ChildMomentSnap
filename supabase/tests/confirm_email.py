"""Exercise signup, confirmation, login and the actual local Edge gateway with Mailpit."""
from contextlib import ExitStack
from html import unescape
import json
from pathlib import Path
import re
import secrets
import sys
import time
from urllib.error import HTTPError
from urllib.parse import urlsplit, parse_qs
from urllib.request import build_opener, HTTPRedirectHandler, ProxyHandler, Request
from uuid import uuid4


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def local_origin(value):
    url = urlsplit(value)
    if url.port is None or url.port < 1024 or value.rstrip("/") != f"http://127.0.0.1:{url.port}":
        raise SystemExit("This test only accepts a disposable loopback stack and Mailpit")
    return value.rstrip("/")


def verify(state):
    api = local_origin(state["API_URL"])
    mail = local_origin(state["MAILPIT_URL"])
    public = {"apikey": state["PUBLISHABLE_KEY"]}
    admin = {"apikey": state["SECRET_KEY"]}
    http = build_opener(ProxyHandler({}), NoRedirect())

    def call(path, body=None, headers=None, method=None, expected=(200, 201, 204), mailbox=False):
        origin = mail if mailbox else api
        send = {} if mailbox else dict(public if headers is None else headers)
        if body is not None:
            send["Content-Type"] = "application/json"
            body = json.dumps(body).encode()
        try:
            response = http.open(Request(origin + path, body, send, method=method), timeout=12)
        except HTTPError as error:
            response = error
        with response:
            if response.status not in expected:
                raise RuntimeError(f"{path.split('?')[0]} returned {response.status}")
            if response.status in (302, 303):
                # Never open the redirect or log its URL, which can contain session tokens.
                landing = urlsplit(response.headers.get("Location", ""))
                if landing._replace(query="", fragment="").geturl() != "http://127.0.0.1:3000/confirm/":
                    raise RuntimeError("Auth should redirect to the confirmation page")
                return None
            raw = response.read()
            if not raw or response.status >= 400 or method == "DELETE":
                return None
            return json.loads(raw)

    def messages():
        return call("/api/v1/messages", mailbox=True)["messages"]

    if call("/auth/v1/settings").get("mailer_autoconfirm") is not False:
        raise SystemExit("Enable email confirmation before running this test")
    if call("/auth/v1/admin/users?per_page=1", headers=admin)["users"] or messages():
        raise SystemExit("Use an empty local stack and an empty Mailpit inbox")
    credentials = {"email": f"confirm-{uuid4().hex}@example.com",
                   "password": secrets.token_urlsafe(32) + "Aa1!"}
    user = None
    message = None
    try:
        signup = call("/auth/v1/signup", credentials)
        user = signup["id"]
        if "access_token" in signup or not re.fullmatch(r"[0-9a-f-]{36}", user):
            raise RuntimeError("Unexpected signup response")
        token_path = "/auth/v1/token?grant_type=password"
        call(token_path, credentials, expected=(400, 422))
        print("PASS no access token or password session before confirmation")
        for _ in range(50):
            found = [m for m in messages() if [t["Address"] for t in m["To"]] == [credentials["email"]]]
            if found:
                break
            time.sleep(0.1)
        if len(found) != 1 or not re.fullmatch(r"[0-9A-Za-z_-]+", found[0]["ID"]):
            raise RuntimeError("Expected one new local confirmation message")
        message = found[0]["ID"]
        html = call("/api/v1/message/" + message, mailbox=True)["HTML"]
        if "가입 이메일 확인하기" not in html:
            raise RuntimeError("Korean confirmation email template missing")
        links = [urlsplit(unescape(link)) for link in re.findall(r"""href=["']([^"']+)["']""", html)]
        links = [link for link in links if link.path == "/auth/v1/verify"]
        if len(links) != 1 or parse_qs(links[0].query).get("type") != ["signup"]:
            raise RuntimeError("Invalid confirmation URL")
        if links[0]._replace(path="", query="", fragment="").geturl() != api:
            raise RuntimeError("Confirmation URL must use the local API origin")
        # Only the loopback gateway can receive the token, even with an erroneous email template.
        call(links[0].path + "?" + links[0].query, headers={}, expected=(302, 303))
        signed = call(token_path, credentials)
        if signed["user"]["id"] != user or not signed["user"].get("email_confirmed_at"):
            raise RuntimeError("Unexpected confirmed user")
        print("PASS local Mailpit link and confirmed password sign-in")
        auth = dict(public, Authorization="Bearer " + signed["access_token"])
        status = "/functions/v1/diary-draft"
        call(status, {"action": "status"}, expected=(401, 403))
        call(status, {"action": "status"}, headers=auth, expected=(403,))
        register = "/rest/v1/rpc/family_register"
        call(register, {"p_display_name": "메일테스트", "p_adult": True, "p_terms": True}, headers=auth)
        response = call(status, {"action": "status"}, headers=auth)
        if response.get("enabled") is not False or response.get("policyVersion") is not None:
            raise RuntimeError("Expected an unconfigured provider in this disposable stack")
        call("/functions/v1/family-cleanup", {}, headers=auth, expected=(401, 403, 503))
        print("PASS real local gateway rejects unauthenticated AI and user-initiated cleanup, AI off")
    finally:
        # An unavailable mailbox must not block cleanup of this test's Auth account.
        with ExitStack() as cleanup:
            if user and re.fullmatch(r"[0-9a-f-]{36}", user):
                cleanup.callback(call, "/auth/v1/admin/users/" + user, method="DELETE", headers=admin)
            if message:
                cleanup.callback(call, "/api/v1/messages", {"IDs": [message]}, method="DELETE", mailbox=True)
    if messages() or call("/auth/v1/admin/users?per_page=1", headers=admin)["users"]:
        raise RuntimeError("Local signup test cleanup failed")
    print("PASS removed temporary account and message")


if __name__ == "__main__":
    if len(sys.argv) != 3 or sys.argv[1] != "--isolated-disposable":
        raise SystemExit("Pass --isolated-disposable and a local stack status JSON file")
    verify(json.loads(Path(sys.argv[2]).read_text()))
