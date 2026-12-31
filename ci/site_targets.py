"""Read a website deployment plan or apply its exact, separately approved bytes."""
import hashlib
from http.client import HTTPSConnection
import json
from pathlib import Path
import re
import uuid

ROOT = Path(__file__).resolve().parents[1] / "outputs/AWS"
REGION = "ca-central-1"
ACCOUNT_HASH = "26c6b6bc68e2e1d11756f624f0e2da6e30f8d100141bd807142694427da4aa0f"
PATIENT = "project-gee-com-web"
FOUNDER = "project-g-regional-prod"
ANSWERS = "project-gee-com-answers"
TEMPLATES = {PATIENT: "gee-com/Site.yml", FOUNDER: "prod/Regional.yml"}
PAGE = "gee-com.html"
ASSETS = ("Project-G.svg", "style.css", "index.html")  # HTML last
MIME = {PAGE: "text/html", "index.html": "text/html", "style.css": "text/css",
        "Project-G.svg": "image/svg+xml"}
SHIELD = {"BlockPublicAcls", "IgnorePublicAcls", "BlockPublicPolicy", "RestrictPublicBuckets"}
HEADERS = ("ContentType", "CacheControl", "ContentLanguage", "Metadata")


def require(ok, reason):
    if not ok:
        raise RuntimeError(reason)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def fingerprint(value):
    return digest(json.dumps(value, sort_keys=True, separators=(",", ":")).encode())


def page_key(data):
    return "gee-com/" + digest(data) + ".html"


def validate(files, sha, answer):
    require(set(files) in ({PAGE}, set(ASSETS), {*ASSETS, PAGE}), "Unexpected site selection")
    require(re.fullmatch("[0-9a-f]{40}", sha), "Expected a full GitHub commit")
    for key, data in files.items():
        require(type(data) is bytes and 0 < len(data) <= 6_000_000, "Invalid public file size")
        data.decode("utf-8")
    if PAGE in files:
        page = files[PAGE]
        require(isinstance(answer, str) and re.fullmatch("[0-9a-f]{16}", answer)
                and f'"version":"{answer}"'.encode() in page
                and page.count(b"<!--GEE_PAGE-->") == 4 and page.count(b"<!--GEE_ESSAY-->") == 1
                and page.count(b"GEE_NONCE") == 4, "Unexpected patient document or answer version")
    if "index.html" in files:
        require(all(token in files["index.html"] for token in
                    (b"ENTRY_NONCE", b"BOOK_NONCE", b"gee-launch", b'id="auth"'))
                and b"<svg" in files["Project-G.svg"] and b"{" in files["style.css"],
                "Unexpected founder site assets")


def probe(host, path, mime, markers=(), exact=None):
    # No redirects, visitor counts, cookies or live questions.
    channel = HTTPSConnection(host, timeout=20)
    try:
        channel.request("GET", path, headers={"Sec-Purpose": "prefetch", "Purpose": "prefetch",
                                            "DNT": "1", "Sec-GPC": "1", "Accept-Encoding": "identity"})
        response = channel.getresponse()
        body = response.read(6_000_001)
        require(response.status == 200 and response.headers.get_content_type() == mime
                and 0 < len(body) <= 6_000_000 and all(x in body for x in markers)
                and (exact is None or body == exact), f"Public check failed at {host}{path}")
        if mime == "text/html":
            require(b"<!--GEE_" not in body and b"GEE_NONCE" not in body
                    and b"/statistics/health" not in body
                    and "no-store" in response.headers.get("Cache-Control", "")
                    and "nonce-" in response.headers.get("Content-Security-Policy", ""),
                    f"Unexpected preview or privacy headers at {host}{path}")
    finally:
        channel.close()


def verify_public(files, answer):
    for prefix in ("", "www."):
        if PAGE in files:
            probe(prefix + "projectgee.com", "/", "text/html", (answer.encode(),))
            probe(prefix + "projectgee.com", "/rights", "text/html", (b"<html",))
        if "index.html" in files:
            host = prefix + "gabrielisntcrazy.com"
            probe(host, "/landing", "text/html", (b"gee-launch",))
            for name in ASSETS[:-1]:
                probe(host, "/" + name, MIME[name], exact=files[name])


class Targets:
    def __init__(self, session, files, sha, answer):
        self.files, self.sha, self.answer = dict(files), sha, answer
        validate(self.files, sha, answer)
        require(session.region_name == REGION, "Unexpected AWS region")
        self.account = session.client("sts").get_caller_identity()["Account"]
        require(digest(self.account.encode()) == ACCOUNT_HASH, "Unexpected AWS account")
        self.cf, self.s3 = session.client("cloudformation"), session.client("s3")
        self.stacks, self.targets, self.old = {}, {}, {}
        self.token = "GeeWeb-" + uuid.uuid4().hex
        self.writes = {}
        self.switch_attempted = False

    def stack(self, name):
        row = self.cf.describe_stacks(StackName=name)["Stacks"][0]
        require(row["StackStatus"] in ("CREATE_COMPLETE", "UPDATE_COMPLETE")
                and row["StackId"].startswith(f"arn:aws:cloudformation:{REGION}:{self.account}:stack/{name}/"),
                "Stack busy or unexpected target")
        if name in TEMPLATES:
            original = self.cf.get_template(StackName=row["StackId"], TemplateStage="Original")["TemplateBody"]
            require(original == (ROOT / TEMPLATES[name]).read_text(encoding="utf-8"),
                    "Live template differs from reviewed checkout. Reconcile it separately.")
        return dict(id=row["StackId"], stamp=str(row.get("LastUpdatedTime", row.get("CreationTime"))),
                    params={p["ParameterKey"]: p["ParameterValue"] for p in row["Parameters"]},
                    outputs={p["OutputKey"]: p["OutputValue"] for p in row["Outputs"]})

    def storage(self, bucket, kms, names):
        require(kms.startswith(f"arn:aws:kms:{REGION}:{self.account}:key/"), "Unexpected KMS key")
        opts = dict(Bucket=bucket, ExpectedBucketOwner=self.account)
        shield = self.s3.get_public_access_block(**opts)["PublicAccessBlockConfiguration"]
        require(set(shield) == SHIELD and all(shield.values()) and
                self.s3.get_bucket_versioning(**opts).get("Status") == "Enabled",
                "Site storage needs versioning and all public access blocks")
        for name in names:
            self.targets[name] = (opts, kms)

    def read(self, name, key=None):
        opts, kms = self.targets[name]
        if key is None:
            key = self.stacks[PATIENT]["params"]["PageKey"] if name == PAGE else name
        row = self.s3.get_object(**opts, Key=key)
        with row["Body"] as stream:
            data = stream.read(6_000_001)
        require(0 < len(data) <= 6_000_000 and row.get("VersionId") not in (None, "", "null")
                and row.get("ServerSideEncryption") == "aws:kms" and row.get("SSEKMSKeyId") == kms
                and row["ContentType"].split(";")[0] == MIME[name] and not row.get("ContentEncoding")
                and (name != PAGE or page_key(data) == key), "Unsafe or unexpected website object")
        return dict(data=data, version=row["VersionId"], etag=row["ETag"],
                    headers={k: row[k] for k in HEADERS if k in row})

    def inspect(self):
        if PAGE in self.files:
            web = self.stacks[PATIENT] = self.stack(PATIENT)
            answers = self.stacks[ANSWERS] = self.stack(ANSWERS)
            props = web["params"]
            require(set(props) == {"Website", "KeyArn", "PageKey", "AnswerGatewayArn", "Daily", "Visitors"}
                    and re.fullmatch(r"gee-com/[0-9a-f]{64}\.html", props["PageKey"])
                    and answers["outputs"]["Revision"] == self.answer
                    and answers["params"]["Gateway"] == web["outputs"]["Gateway"],
                    "Patient page and answer gateway are incompatible")
            self.storage(props["Website"], props["KeyArn"], (PAGE,))
        if "index.html" in self.files:
            self.stacks[FOUNDER] = self.stack(FOUNDER)
            out = self.stacks[FOUNDER]["outputs"]
            self.storage(out["Bucket"], out["KeyArn"], ASSETS)
        changes = {}
        for name, data in self.files.items():
            old = self.old[name] = self.read(name)
            changes[name] = dict(key=page_key(data) if name == PAGE else name,
                                 before_sha256=digest(old["data"]), after_sha256=digest(data),
                                 before_version_hash=fingerprint(old["version"]), changed=old["data"] != data)
        return dict(sha=self.sha, answer_revision=self.answer, region=REGION, account_hash=ACCOUNT_HASH,
                    stacks={k: fingerprint(v) for k, v in self.stacks.items()}, files=changes)

    def stable(self):
        for name, state in self.stacks.items():
            require(self.stack(name) == state, "A separate release changed the stack")

    def put(self, name, key, data, headers, **guard):
        opts, kms = self.targets[name]
        return self.s3.put_object(**opts, Key=key, Body=data, **headers, **guard,
                                  ServerSideEncryption="aws:kms", SSEKMSKeyId=kms, ChecksumAlgorithm="SHA256")

    def switch(self, target, token):
        web = self.stacks[PATIENT]
        args = [dict(ParameterKey=k, ParameterValue=target) if k == "PageKey"
                else dict(ParameterKey=k, UsePreviousValue=True) for k in web["params"]]
        self.cf.update_stack(StackName=web["id"], UsePreviousTemplate=True, Parameters=args,
                             Capabilities=["CAPABILITY_IAM"], ClientRequestToken=token)
        self.cf.get_waiter("stack_update_complete").wait(
            StackName=web["id"], WaiterConfig={"Delay": 5, "MaxAttempts": 150})
        current = self.stack(PATIENT)
        require(current == dict(web, stamp=current["stamp"], params=dict(web["params"], PageKey=target)),
                "Unexpected website configuration after switch")
        self.stacks[PATIENT] = current

    def patient(self):
        data = self.files[PAGE]
        key = page_key(data)
        try:
            self.put(PAGE, key, data, dict(ContentType="text/html; charset=utf-8", CacheControl="no-store",
                                          Metadata={"revision": self.sha}), IfNoneMatch="*")
        except Exception as exc:
            if getattr(exc, "response", {}).get("Error", {}).get("Code") not in ("PreconditionFailed", "412"):
                raise
        require(self.read(PAGE, key)["data"] == data, "Patient staging mismatch")
        self.stable()
        require(self.read(PAGE) == self.old[PAGE], "Prior page changed during staging")
        self.switch_attempted = True
        self.switch(key, self.token)

    def founder(self, name):
        old, data = self.old[name], self.files[name]
        self.stable()
        require(self.read(name) == old, "An asset changed before publication")
        headers = dict(old["headers"], Metadata={"revision": self.sha, "gee-transaction": self.token})
        self.writes[name] = None  # Also recover after a lost PutObject response.
        version = self.put(name, name, data, headers, IfMatch=old["etag"])["VersionId"]
        self.writes[name] = version
        current = self.read(name)
        require(current["version"] == version and current["data"] == data, "Asset readback failed")

    def undo_asset(self, name):
        old, current = self.old[name], self.read(name)
        if current == old:
            return
        require(current["headers"].get("Metadata", {}).get("gee-transaction") == self.token
                and current["data"] == self.files[name] and self.writes[name] in (None, current["version"]),
                "Other publisher owns the asset")
        version = self.put(name, name, old["data"], old["headers"], IfMatch=current["etag"])["VersionId"]
        restored = self.read(name)
        require(restored["version"] == version and restored["data"] == old["data"]
                and restored["headers"] == old["headers"], "Restore verification failed")

    def undo_patient(self):
        old = page_key(self.old[PAGE]["data"])
        current = self.stack(PATIENT)
        saved = self.stacks[PATIENT]
        require(current["id"] == saved["id"] and self.read(PAGE, old) == self.old[PAGE], "Prior page changed")
        if current["params"]["PageKey"] == old:
            return
        events = self.cf.describe_stack_events(StackName=current["id"])["StackEvents"]
        latest = next(e for e in events if e.get("PhysicalResourceId") == current["id"]
                      and e.get("ResourceType") == "AWS::CloudFormation::Stack"
                      and e.get("ResourceStatus") == "UPDATE_COMPLETE")
        require(latest.get("ClientRequestToken") == self.token and
                current["params"] == dict(saved["params"], PageKey=page_key(self.files[PAGE])),
                "Other publisher owns the stack")
        self.stacks[PATIENT] = current
        self.switch(old, self.token + "-restore")
        require(self.read(PAGE) == self.old[PAGE], "Page restore verification failed")

    def publish(self):
        self.stable()
        try:
            if PAGE in self.files and self.old[PAGE]["data"] != self.files[PAGE]:
                self.patient()
            for name in ASSETS:
                if name in self.files and self.old[name]["data"] != self.files[name]:
                    self.founder(name)
            self.stable()
            for name, data in self.files.items():
                require(self.read(name)["data"] == data, "Site content changed during verification")
            verify_public(self.files, self.answer)
            self.stable()
        except Exception as exc:
            errors = []
            for name in reversed(self.writes):
                try:
                    self.undo_asset(name)
                except Exception:
                    errors.append(name)
            if self.switch_attempted:
                try:
                    self.undo_patient()
                except Exception:
                    errors.append(PAGE)
            if errors:
                raise RuntimeError("Manual recovery required for " + ", ".join(errors)) from exc
            raise


def plan(session, files, sha, answer_revision):
    return Targets(session, files, sha, answer_revision).inspect()


def apply(session, files, sha, answer_revision, expected_plan):
    targets = Targets(session, files, sha, answer_revision)
    require(targets.inspect() == expected_plan, "The reviewed plan is stale or does not match this release")
    targets.publish()
