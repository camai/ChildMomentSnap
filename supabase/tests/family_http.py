"""Exercise local Auth, PostgREST and private Storage with disposable synthetic accounts."""
import base64
from contextlib import ExitStack
from http.client import HTTPException
import json
import sys
import uuid
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.parse import urlparse
from urllib.request import Request, build_opener, HTTPRedirectHandler, ProxyHandler


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


env = json.loads(Path(sys.argv[1]).read_text())
base = env["API_URL"].rstrip("/")
endpoint = urlparse(base)
if endpoint.port is None or endpoint.port < 1024 or base != f"http://127.0.0.1:{endpoint.port}":
    raise SystemExit("This test only accepts local, loopback Supabase.")
http = build_opener(ProxyHandler({}), NoRedirect())
headers = {"apikey": env["PUBLISHABLE_KEY"]}
admin = {"apikey": env["SECRET_KEY"]}
users = []
objects = []
families = {}
run = uuid.uuid4().hex
# Synthetic 8×8 mint square, no participant data.
image = base64.b64decode(
    "/9j/4AAQSkZJRgABAgAAAQABAAD//gAPTGF2YzYzLjEuMTAyAP/bAEMACAQEBAQEBQUFBQUFBgYGBgYGBgYGBgYGBg"
    "cHBwgICAcHBwYGBwcICAgICQkJCAgICAkJCgoKDAwLCw4ODhERFP/EAEwAAQEAAAAAAAAAAAAAAAAAAAAHAQEBAAAA"
    "AAAAAAAAAAAAAAACBRABAAAAAAAAAAAAAAAAAAAAABEBAAAAAAAAAAAAAAAAAAAAAP/AABEIAAgACAMBIgACEQADEQ"
    "D/2gAMAwEAAhEDEQA/AK4ASK//2Q=="
)


def send(path, auth, data=None, method="POST", reject=False, binary=False):
    options = dict(auth)
    if isinstance(data, bytes):
        options.update({"Content-Type": "image/jpeg", "x-upsert": "false"})
    elif data is not None:
        options["Content-Type"] = "application/json"
        data = json.dumps(data).encode()
    req = Request(base + path, data, options, method=method)
    try:
        with http.open(req, timeout=12) as response:
            body = response.read()
    except HTTPError as error:
        detail = error.read()
        if reject and error.code in (400, 401, 403, 404, 409):
            return None
        reason = json.loads(detail).get("code", "unavailable") if detail.startswith(b"{") else "unavailable"
        raise AssertionError(f"{path.split('/')[1]} {path.split('/')[-1][:20]} {error.code} {reason}") from None
    if reject:
        raise AssertionError(f"Unexpected access to {path.split('/')[-1][:20]}")
    return body if binary else (json.loads(body) if body else None)


def rpc(auth, name, reject=False, **args):
    return send("/rest/v1/rpc/family_" + name, auth, {"p_" + k: v for k, v in args.items()}, reject=reject)


def login(index):
    fields = {"email": f"fixture-{run}-{index}@example.com", "password": uuid.uuid4().hex}
    user_id = send("/auth/v1/admin/users", admin, dict(fields, email_confirm=True))["id"]
    users.append(user_id)
    session = send("/auth/v1/token?grant_type=password", headers, fields)
    auth = dict(headers, Authorization="Bearer " + session["access_token"])
    assert rpc(auth, "state")["profile"] is None
    rpc(auth, "register", display_name="테스트" + str(index), adult=True, terms=True)
    return auth


def get(auth, path, reject=False):
    return send("/storage/v1/object/authenticated/family-photos/" + path,
                auth, method="GET", reject=reject, binary=True)


def upload(auth, path, reject=False):
    send("/storage/v1/object/family-photos/" + path, auth, image, reject=reject)
    if not reject:
        objects.append(path)


def create_family(auth, user_id, nicknames):
    # A lost response can still mean the family was created. Retain the owner until verified.
    families[user_id] = (auth, None)
    created = rpc(auth, "create", nicknames=nicknames)
    families[user_id] = (auth, created["family_id"])
    return created


def close_family(auth, user_id, family_id):
    # Only close a space created by this run, using its current scope and the owner's token.
    for attempt in range(2):
        try:
            scope = rpc(auth, "state")
            if scope["user_id"] != user_id:
                raise RuntimeError("Unexpected test account")
            if scope["family_id"] is None:
                break  # The first request may have succeeded before its reply was lost.
            if (scope["family_id"] != family_id or scope["role"] != "admin" or
                    any(member["id"] not in users for member in scope["members"])):
                raise RuntimeError("Unexpected membership in the disposable family")
            closed = rpc(auth, "leave", family_id=family_id, scope_version=scope["scope_version"], close=True)
            if closed["family_id"] is not None:
                raise RuntimeError("Test family was not closed")
            break
        except (URLError, ConnectionError, TimeoutError, HTTPException):
            if attempt:
                raise
    del families[user_id]


def remove_login(user_id):
    if user_id in families:
        raise RuntimeError("Family closure unconfirmed. Kept its local owner for recovery.")
    send("/auth/v1/admin/users/" + user_id, admin, method="DELETE")


def join(auth, role):
    scope = rpc(owner, "state")
    invite = rpc(owner, "invite", family_id=fid, role=role, scope_version=scope["scope_version"])
    pending = rpc(auth, "accept", code=invite["code"])
    assert pending["children"] == [] and pending["diary_count"] == 0
    assert pending["members"] == [] and pending["family_id"] is None
    assert pending["join_reference"] == invite["id"][:8]
    rpc(auth, "accept", code=invite["code"], reject=True)
    rpc(auth, "diaries", family_id=fid, reject=True)
    get(auth, photo, reject=True)
    scope = rpc(owner, "state")
    assert scope["diary_count"] == 1 and len(scope["children"]) == 2
    rpc(owner, "approve", invite_id=invite["id"], scope_version=scope["scope_version"])
    approved = rpc(auth, "state")
    assert approved["role"] == role and "join_reference" not in approved
    assert len(rpc(auth, "diaries", family_id=fid)) == 1
    assert get(auth, photo) == image


try:
    owner, writer, viewer, stranger = [login(i) for i in range(4)]
    print("PASS 4 Auth sessions and adult profiles")
    group = create_family(owner, users[0], ["첫째", "둘째"])
    create_family(stranger, users[3], ["다른 가족"])
    fid = group["family_id"]
    eid, rid = str(uuid.uuid4()), str(uuid.uuid4())
    photo = f"{fid}/{users[0]}/{eid}/{rid}/photo.jpg"
    thumb = photo.replace("photo.jpg", "thumb.jpg")
    upload(owner, photo)
    upload(owner, thumb)
    entry = dict(family_id=fid, scope_version=group["scope_version"], id=eid, request_id=rid,
                 revision=0, recorded_on="2024-02-29", created_at_millis=1739000000000,
                 content="테스트", child_ids=[c["id"] for c in group["children"]],
                 photo_path=photo, thumbnail_path=thumb)
    result = rpc(owner, "save", **entry)
    assert result["revision"] == 1 and result == rpc(owner, "save", **entry)
    assert get(owner, photo) == image
    assert get(owner, thumb) == image
    rpc(stranger, "diaries", family_id=fid, reject=True)
    get(stranger, photo, reject=True)
    get(headers, photo, reject=True)
    print("PASS Authenticated private photo and thumbnail, duplicate save, outsider denied")
    join(writer, "guardian")
    join(viewer, "viewer")
    assert get(viewer, thumb) == image
    print("PASS No pending access, repeated acceptance blocked, historical album available after approval")
    scope = rpc(owner, "state")
    post = dict(entry, scope_version=scope["scope_version"], id=str(uuid.uuid4()), photo_path=None,
                thumbnail_path=None, request_id=str(uuid.uuid4()))
    rpc(viewer, "save", reject=True, **post)
    upload(viewer, f"{fid}/{users[2]}/{post['id']}/{post['request_id']}/photo.jpg", reject=True)
    rpc(writer, "save", **post)
    assert len(rpc(viewer, "diaries", family_id=fid)) == 2
    delete = dict(family_id=fid, id=post["id"], request_id=str(uuid.uuid4()), revision=1)
    for account in (owner, viewer, stranger):
        rpc(account, "delete", reject=True, **delete)
        rpc(account, "save", reject=True, **dict(post, revision=1, request_id=str(uuid.uuid4())))
    rpc(viewer, "hide", id=eid, hidden=True)
    assert next(e for e in rpc(viewer, "diaries", family_id=fid) if e["id"] == eid)["hidden"]
    assert not any(e["hidden"] for e in rpc(writer, "diaries", family_id=fid))
    print("PASS Author-only updates and deletes, viewer upload denied, per-viewer album hiding")
    rpc(owner, "member", user_id=users[2], role="remove",
        family_id=fid, scope_version=rpc(owner, "state")["scope_version"])
    removed = rpc(viewer, "state")
    assert removed["join_status"] == "revoked" and "join_reference" not in removed
    assert not (removed["members"] or removed["children"] or removed["diary_count"] or removed["family_id"])
    get(viewer, photo, reject=True)
    get(viewer, thumb, reject=True)
    rpc(viewer, "diaries", family_id=fid, reject=True)
    rpc(writer, "delete", **delete)
    rpc(writer, "save", reject=True, **post)
    rpc(owner, "delete", family_id=fid, id=eid, request_id=str(uuid.uuid4()), revision=1)
    get(writer, photo, reject=True)
    get(writer, thumb, reject=True)
    assert rpc(owner, "diaries", family_id=fid) == []
    print("PASS Revocation and tombstones prevent late writes and reads")
finally:
    # Attempt independent cleanup even if one family cannot be closed.
    with ExitStack() as cleanup:
        for user_id in users:
            cleanup.callback(remove_login, user_id)
        if objects:
            cleanup.callback(send, "/storage/v1/object/family-photos", admin, {"prefixes": objects}, method="DELETE")
        for user_id, (auth, family_id) in families.items():
            cleanup.callback(close_family, auth, user_id, family_id)
    print("PASS closed disposable families before removing their photos and logins")
