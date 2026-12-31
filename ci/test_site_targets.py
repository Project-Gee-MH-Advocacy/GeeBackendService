"""Offline integration tests for site staging, conditional writes and recovery."""
from email.message import Message
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch, Mock

import site_targets as t


SHA = "a" * 40
VERSION = "b" * 16
PAGE = (b'<!--GEE_PAGE-->' * 4 + b'<!--GEE_ESSAY-->' + b'GEE_NONCE' * 4
        + f'"version":"{VERSION}"'.encode())
FOUNDER = {"index.html": b'ENTRY_NONCE BOOK_NONCE gee-launch id="auth"',
           "style.css": b"body{}", "Project-G.svg": b"<svg/>"}
ALL = {**FOUNDER, t.PAGE: PAGE}
OLD = t.page_key(b"prior")
ACCOUNT = "0" * 12


class Cloud:
    region_name = t.REGION

    def __init__(self):
        self.key = f"arn:aws:kms:{t.REGION}:{ACCOUNT}:key/test"
        self.web = dict(Website="site", KeyArn=self.key, PageKey=OLD, Visitors="v", Daily="d",
                        AnswerGatewayArn="gateway")
        self.properties = {t.PATIENT: self.web, t.ANSWERS: {"Gateway": "api"}, t.FOUNDER: {}}
        self.outputs = {t.PATIENT: {"Gateway": "api"}, t.ANSWERS: {"Revision": VERSION},
                        t.FOUNDER: {"Bucket": "site", "KeyArn": self.key}}
        self.objects = {}
        self.changes = []
        self.public = False
        self.token = None
        self.lost = None
        self.versioning = "Enabled"
        for name in (*t.ASSETS, t.PAGE):
            self.objects[OLD if name == t.PAGE else name] = dict(
                ContentType=t.MIME[name], Body=b"prior", ETag='"prior"', VersionId="base",
                Metadata={"prior": "1"}, CacheControl="no-store",
                ServerSideEncryption="aws:kms", SSEKMSKeyId=self.key)

    def client(self, name):
        if name not in ("sts", "cloudformation", "s3"):
            raise AssertionError("Unexpected client " + name)
        return self

    def get_caller_identity(self):
        return {"Account": ACCOUNT}

    def describe_stacks(self, StackName):
        return {"Stacks": [dict(StackStatus="UPDATE_COMPLETE",
                                 StackId=f"arn:aws:cloudformation:{t.REGION}:{ACCOUNT}:stack/{StackName}/one",
                                 Parameters=[dict(ParameterKey=k, ParameterValue=v)
                                             for k, v in self.properties[StackName].items()],
                                 Outputs=[dict(OutputKey=k, OutputValue=v)
                                          for k, v in self.outputs[StackName].items()])]}

    def get_template(self, **_):
        return {"TemplateBody": "reviewed"}

    def update_stack(self, StackName, UsePreviousTemplate, Parameters, ClientRequestToken, Capabilities):
        if not (UsePreviousTemplate and Capabilities == ["CAPABILITY_IAM"] and
                StackName.endswith("/" + t.PATIENT + "/one")):
            raise AssertionError("Unexpected stack write")
        changes = {p["ParameterKey"]: p["ParameterValue"] for p in Parameters if not p.get("UsePreviousValue")}
        if changes.keys() != {"PageKey"} or changes["PageKey"] not in self.objects:
            raise AssertionError("Unexpected parameters")
        self.web.update(changes)
        self.token = ClientRequestToken
        self.changes.append("switch")

    def get_waiter(self, name):
        return Mock()

    def describe_stack_events(self, StackName):
        return {"StackEvents": [dict(ClientRequestToken=self.token, PhysicalResourceId=StackName,
                                     ResourceType="AWS::CloudFormation::Stack", ResourceStatus="UPDATE_COMPLETE")]}

    def get_public_access_block(self, **_):
        return {"PublicAccessBlockConfiguration": dict.fromkeys(t.SHIELD, not self.public)}

    def get_bucket_versioning(self, **_):
        return {"Status": self.versioning}

    def get_object(self, Key, **_):
        obj = self.objects[Key]
        return dict(obj, Body=io.BytesIO(obj["Body"]))

    def put_object(self, Bucket, Key, ExpectedBucketOwner, IfMatch=None, IfNoneMatch=None,
                   ChecksumAlgorithm=None, **row):
        if (Bucket != "site" or ExpectedBucketOwner != ACCOUNT or ChecksumAlgorithm != "SHA256"
                or row["SSEKMSKeyId"] != self.key or row["ServerSideEncryption"] != "aws:kms"):
            raise AssertionError("Unprotected write")
        if Key.startswith("gee-com/"):
            if IfNoneMatch != "*" or Key != t.page_key(row["Body"]):
                raise AssertionError("Mutable page")
            if Key in self.objects:
                error = RuntimeError("Already staged")
                error.response = {"Error": {"Code": "PreconditionFailed"}}
                raise error
        elif IfMatch != self.objects[Key]["ETag"]:
            raise AssertionError("Unconditional update")
        self.changes.append(Key)
        version = str(len(self.changes))
        self.objects[Key] = dict(row, VersionId=version, ETag='"' + version + '"')
        if self.lost == Key:
            self.lost = None
            raise TimeoutError("Lost response")
        return {"VersionId": version}


class Checks(unittest.TestCase):
    def setUp(self):
        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        for path in t.TEMPLATES.values():
            (root / path).parent.mkdir(parents=True)
            (root / path).write_text("reviewed")
        self.enterContext(patch.object(t, "ROOT", root))
        self.enterContext(patch.object(t, "ACCOUNT_HASH", t.digest(ACCOUNT.encode())))
        self.probe = self.enterContext(patch.object(t, "verify_public"))
        self.aws = Cloud()

    def plan(self, files=ALL, answer=VERSION):
        return json.loads(json.dumps(t.plan(self.aws, files, SHA, answer)))

    def test_both_sites_and_idempotent_reapply(self):
        review = self.plan()
        self.assertEqual(self.aws.changes, [])
        self.assertNotIn(ACCOUNT, json.dumps(review))
        t.apply(self.aws, ALL, SHA, VERSION, review)
        self.assertEqual(self.aws.changes, [t.page_key(PAGE), "switch", *t.ASSETS])
        self.assertEqual(self.aws.web["PageKey"], t.page_key(PAGE))
        self.aws.changes.clear()
        t.apply(self.aws, ALL, SHA, VERSION, self.plan())
        self.assertEqual(self.aws.changes, [])

    def test_single_sites(self):
        del self.aws.properties[t.ANSWERS]
        t.apply(self.aws, FOUNDER, SHA, None, self.plan(FOUNDER, None))
        self.assertEqual(self.aws.changes, list(t.ASSETS))
        self.aws = Cloud()
        del self.aws.properties[t.FOUNDER]
        files = {t.PAGE: PAGE}
        t.apply(self.aws, files, SHA, VERSION, self.plan(files))
        self.assertEqual(self.aws.changes, [t.page_key(PAGE), "switch"])

    def test_reject_unexpected_files_and_unverified_revision(self):
        for files in ({}, {"workers.zip": b"private"}, {"index.html": b"partial"},
                      {**ALL, t.PAGE: b"invalid"}, {**ALL, "style.css": b""}):
            with self.assertRaises(RuntimeError):
                self.plan(files)
        with self.assertRaises(RuntimeError):
            self.plan(ALL, "c" * 16)
        self.assertEqual(self.aws.changes, [])

    def test_preflight_guards(self):
        actions = [lambda c: setattr(c, "region_name", "elsewhere"),
                   lambda c: setattr(c, "public", True),
                   lambda c: setattr(c, "versioning", "Suspended"),
                   lambda c: c.objects[OLD].update(Body=b"changed"),
                   lambda c: c.objects["style.css"].update(SSEKMSKeyId="wrong"),
                   lambda c: c.objects["index.html"].update(VersionId="null"),
                   lambda c: c.outputs[t.ANSWERS].update(Revision="changed"),
                   lambda c: c.properties[t.ANSWERS].update(Gateway="different")]
        for change in actions:
            self.aws = Cloud()
            change(self.aws)
            with self.assertRaises(RuntimeError):
                self.plan()
        self.aws = Cloud()
        with patch.object(t, "ACCOUNT_HASH", "different"), self.assertRaises(RuntimeError):
            self.plan()
        with patch.object(self.aws, "get_template", return_value={"TemplateBody": "other"}), self.assertRaises(RuntimeError):
            self.plan()

    def test_review_staleness(self):
        review = self.plan()
        self.aws.objects["index.html"]["VersionId"] = "different"
        with self.assertRaisesRegex(RuntimeError, "stale"):
            t.apply(self.aws, ALL, SHA, VERSION, review)
        self.assertEqual(self.aws.changes, [])

    def test_lost_response_rolls_back_both_sites(self):
        self.aws.lost = "style.css"
        with self.assertRaises(TimeoutError):
            t.apply(self.aws, ALL, SHA, VERSION, self.plan())
        self.assertEqual(self.aws.web["PageKey"], OLD)
        self.assertEqual(self.aws.changes[-3:], ["style.css", "Project-G.svg", "switch"])
        for key in t.ASSETS:
            self.assertEqual(self.aws.objects[key]["Body"], b"prior")
            self.assertEqual(self.aws.objects[key]["Metadata"], {"prior": "1"})

    def test_failed_preview_restores_then_reuses_immutable_staging(self):
        self.probe.side_effect = RuntimeError("Preview failed")
        with self.assertRaisesRegex(RuntimeError, "Preview failed"):
            t.apply(self.aws, ALL, SHA, VERSION, self.plan())
        self.assertEqual(self.aws.web["PageKey"], OLD)
        self.probe.side_effect = None
        t.apply(self.aws, ALL, SHA, VERSION, self.plan())
        self.assertEqual(self.aws.changes.count(t.page_key(PAGE)), 1)

    def test_never_overwrite_other_publisher(self):
        def race(*args):
            self.aws.objects["index.html"].update(VersionId="newer", Metadata={})
            self.aws.token = "other"
            raise RuntimeError("Preview failed")
        self.probe.side_effect = race
        with self.assertRaisesRegex(RuntimeError, "Manual recovery required for index.html, gee-com.html"):
            t.apply(self.aws, ALL, SHA, VERSION, self.plan())
        self.assertEqual(self.aws.objects["index.html"]["VersionId"], "newer")
        self.assertEqual(self.aws.token, "other")

    @patch.object(t, "HTTPSConnection")
    def test_preview_headers_and_refused_redirect(self, connection):
        channel = connection.return_value
        response = channel.getresponse.return_value
        response.headers = Message()
        response.headers["Content-Type"] = "text/html"
        response.headers["Content-Security-Policy"] = "script-src 'nonce-x'"
        response.headers["Cache-Control"] = "no-store"
        response.status = 200
        response.read.return_value = b"example"
        t.probe("example.invalid", "/", "text/html", (b"example",))
        self.assertEqual(channel.request.call_args.kwargs["headers"]["Purpose"], "prefetch")
        response.status = 302
        with self.assertRaises(RuntimeError):
            t.probe("example.invalid", "/", "text/html")


if __name__ == "__main__":
    unittest.main()
