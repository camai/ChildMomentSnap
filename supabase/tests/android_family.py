"""Run Android's real family client against a dedicated disposable loopback stack."""
import json
import os
from pathlib import Path
import secrets
import re
import selectors
import subprocess
import sys
from tempfile import TemporaryDirectory
from urllib.error import HTTPError
from urllib.parse import urlparse
from urllib.request import Request, build_opener, HTTPRedirectHandler, ProxyHandler
import uuid


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


if len(sys.argv) != 3 or sys.argv[1] != "--isolated-disposable":
    raise SystemExit("Pass --isolated-disposable and a local stack status JSON file")
env = json.loads(Path(sys.argv[2]).read_text())
base = env["API_URL"].rstrip("/")
url = urlparse(base)
if url.port is None or url.port < 1024 or base != f"http://127.0.0.1:{url.port}":
    raise SystemExit("Only a local, disposable Supabase instance is allowed")
http = build_opener(ProxyHandler({}), NoRedirect())
admin = "/auth/v1/admin/users"
bucket = "/storage/v1/object/family-photos"


def api(path, data=None, method="POST"):
    request = Request(base + path, json.dumps(data).encode() if data is not None else None,
                      {"apikey": env["SECRET_KEY"], "Content-Type": "application/json"}, method=method)
    try:
        with http.open(request, timeout=15) as response:
            body = response.read()
            return json.loads(body) if body else None
    except HTTPError as error:
        raise RuntimeError(f"Local fixture failed, HTTP {error.code}") from None


def empty():
    if api(admin, method="GET")["users"] or api("/storage/v1/object/list/family-photos", {"prefix": ""}):
        raise SystemExit("An empty, isolated project is required")


def tests(settings, config, env_file):
    with subprocess.Popen([
        "deno", "run", "--no-lock", "--no-prompt", f"--allow-read={env_file}",
        "--allow-net=127.0.0.1", "supabase/functions/diary-draft/tests/android.ts", env_file
    ], stdout=subprocess.PIPE, text=True) as server:
        try:
            with selectors.DefaultSelector() as selector:
                selector.register(server.stdout, selectors.EVENT_READ)
                if not selector.select(timeout=15):
                    raise RuntimeError("Local draft handler did not start")
            endpoint = server.stdout.readline().strip()
            if not re.fullmatch(r"http://127\.0\.0\.1:[1-9][0-9]{3,4}", endpoint):
                raise RuntimeError("Local draft handler returned an invalid endpoint")
            config.write_text(json.dumps(dict(settings, draftUrl=endpoint)))
            config.chmod(0o600)
            return subprocess.run([
                "./gradlew", "-PcmsLocalSupabaseTest=true", ":core:data:testDebugUnitTest",
                "--tests", "*AndroidFamilyLocalTest", "--max-workers=3", "--console=plain"
            ], env=dict(os.environ, CMS_ANDROID_LOCAL_FIXTURE=str(config)))
        finally:
            server.terminate()


empty()
accounts = []
try:
    for _ in range(3):
        fields = {"email": f"android-{uuid.uuid4().hex}@example.com", "password": secrets.token_hex(20)}
        uid = api(admin, dict(fields, email_confirm=True))["id"]
        accounts.append(dict(id=str(uuid.UUID(uid)), **fields))
    with TemporaryDirectory(prefix="cms-test-") as work:
        # The JVM receives only a loopback URL, the publishable key and synthetic test logins.
        config = Path(work) / "fixture.json"
        result = tests({"url": base, "key": env["PUBLISHABLE_KEY"], "accounts": accounts},
                       config, str(Path(sys.argv[2]).resolve()))
        if result.returncode != 0:
            raise SystemExit(result.returncode)
finally:
    # Restrict cleanup to paths beneath the randomly generated test accounts.
    def children(prefix):
        return api("/storage/v1/object/list/family-photos", {"prefix": prefix})
    objects = []
    for folder in children(""):
        family = str(uuid.UUID(folder["name"]))
        for account in accounts:
            prefix = family + "/" + account["id"] + "/"
            for entry in children(prefix):
                diary = prefix + str(uuid.UUID(entry["name"])) + "/"
                for attempt in children(diary):
                    path = diary + str(uuid.UUID(attempt["name"])) + "/"
                    for photo in children(path):
                        if photo["name"] in ("photo.jpg", "thumb.jpg"):
                            objects.append(path + photo["name"])
    if objects:
        api(bucket, {"prefixes": objects}, method="DELETE")
    for account in reversed(accounts):
        api(admin + "/" + account["id"], method="DELETE")
    empty()
    print("PASS temporary logins and their photos removed")
