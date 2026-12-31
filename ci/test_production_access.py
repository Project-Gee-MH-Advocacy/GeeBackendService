"""Exercise the actual inline page switcher without AWS, the SDK or a YAML dependency."""
import hashlib
import io
import os
from pathlib import Path
import re
import sys
from textwrap import dedent
from types import SimpleNamespace
import unittest
from unittest.mock import Mock, patch


CI = Path(__file__).resolve().parent
ACCESS = (CI / "production-access.yml").read_text(encoding="utf-8")
SITE = (CI.parent / "outputs/AWS/gee-com/Site.yml").read_bytes().decode("utf-8")
PAGE = b"<html>synthetic page</html>"
TARGET = "gee-com/" + hashlib.sha256(PAGE).hexdigest() + ".html"
PRIOR = "gee-com/" + "a" * 64 + ".html"
TOKEN = "GeeWeb-" + "b" * 32
ENV = dict(PATIENT_STACK="patient-stack", BUCKET="patient-site", KEY_ARN="site-key",
           OWNER="000000000000", STACK_ROLE="")


class ProductionAccessTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        # Read the literal YAML block so a change to the deployed handler also changes this test.
        blocks = re.findall(r"(?m)^        ZipFile: \|\n((?:(?: {10}[^\n]*)?\n)+)", ACCESS)
        if len(blocks) != 1:
            raise AssertionError("Expected exactly one inline switch function")
        cls.code = compile(dedent(blocks[0]), "production-access.yml:Switch", "exec")

    def setUp(self):
        self.request = dict(stack_id=ENV["PATIENT_STACK"], previous_key=PRIOR,
                            page_key=TARGET, token=TOKEN)
        self.context = SimpleNamespace(function_version="3")
        self.cf, self.s3 = Mock(), Mock()
        self.params = dict(Website=ENV["BUCKET"], KeyArn=ENV["KEY_ARN"], PageKey=PRIOR,
                           AnswerGatewayArn="gateway", Daily="daily", Visitors="count")
        self.row = dict(StackId=ENV["PATIENT_STACK"], StackStatus="UPDATE_COMPLETE",
                        CreationTime="initial", LastUpdatedTime="unchanged",
                        Parameters=[dict(ParameterKey=k, ParameterValue=v) for k, v in self.params.items()])
        self.cf.describe_stacks.return_value = {"Stacks": [self.row]}
        self.cf.get_template.return_value = {"TemplateBody": SITE}
        self.cf.update_stack.return_value = {"StackId": ENV["PATIENT_STACK"]}
        self.obj = dict(ContentType="text/html; charset=utf-8", ContentLength=len(PAGE),
                        VersionId="version", ServerSideEncryption="aws:kms", SSEKMSKeyId=ENV["KEY_ARN"])
        self.s3.get_object.side_effect = lambda **kw: dict(self.obj, Body=io.BytesIO(PAGE))
        sdk = SimpleNamespace(client={"cloudformation": self.cf, "s3": self.s3}.__getitem__)
        self.module = {}
        with patch.dict(sys.modules, {"boto3": sdk}), patch.dict(os.environ, ENV, clear=True):
            exec(self.code, self.module)

    def invoke(self, request):
        return self.module["handler"](request, self.context)

    def reject(self, request):
        with self.assertRaises(ValueError):
            self.invoke(request)
        self.cf.update_stack.assert_not_called()

    def test_release_role_cannot_edit_infrastructure(self):
        # Guard the specific policy statements independently of the Python implementation.
        _, marker, role = ACCESS.partition("\n  ReleaseRole:\n")
        self.assertTrue(marker)
        self.assertIn("token.actions.githubusercontent.com:environment: prod", role)
        self.assertIn("token.actions.githubusercontent.com:ref: refs/heads/main", role)
        self.assertIn("token.actions.githubusercontent.com:workflow: 'Promote verified websites'", role)
        self.assertIn("repo:Project-Gee-MH-Advocacy@375974457/GeePrivateBackend@1519397221:environment:prod", role)
        actions = {action.strip() for line in re.findall(r"(?m)^ +Action: (.+)$", role)
                   for action in line.strip("[]").split(",")}
        self.assertEqual(actions, {
            "sts:AssumeRoleWithWebIdentity", "cloudformation:DescribeStacks", "cloudformation:GetTemplate",
            "cloudformation:DescribeStackEvents", "lambda:InvokeFunction", "s3:GetBucketPublicAccessBlock",
            "s3:GetBucketVersioning", "s3:GetObject", "s3:PutObject", "kms:Decrypt", "kms:GenerateDataKey",
        })
        self.assertRegex(role, r"Action: lambda:InvokeFunction\s+Resource: !Ref SwitchVersion\d+\n")
        self.assertIn("s3:if-none-match: '*'", role)
        self.assertIn("s3:if-match: 'false'", role)

    def test_publish_and_restore_change_only_page_key(self):
        self.assertEqual(self.module["TEMPLATE_SHA"], hashlib.sha256(SITE.encode()).hexdigest())
        for token in (TOKEN, TOKEN + "-restore"):
            with self.subTest(token=token):
                receipt = self.invoke(dict(self.request, token=token))
                self.assertEqual(receipt, dict(accepted=True, stack_id=ENV["PATIENT_STACK"], token=token))
                self.cf.get_template.assert_called_once_with(StackName=ENV["PATIENT_STACK"], TemplateStage="Original")
                self.s3.get_object.assert_called_once_with(Bucket=ENV["BUCKET"], Key=TARGET,
                                                          ExpectedBucketOwner=ENV["OWNER"])
                args = [dict(ParameterKey=k, ParameterValue=TARGET) if k == "PageKey"
                        else dict(ParameterKey=k, UsePreviousValue=True) for k in sorted(self.params)]
                self.cf.update_stack.assert_called_once_with(
                    StackName=ENV["PATIENT_STACK"], UsePreviousTemplate=True, Parameters=args,
                    Capabilities=["CAPABILITY_IAM"], ClientRequestToken=token)
                self.cf.reset_mock()
                self.s3.reset_mock()

    def test_rejects_extra_missing_or_invalid_inputs(self):
        for key in self.request:
            with self.subTest(key=key):
                self.reject(dict(self.request, **{key: None}))
                self.reject({k: v for k, v in self.request.items() if k != key})
        for key, value in (("stack_id", "another-stack"), ("previous_key", TARGET), ("token", "invalid"),
                           ("token", TOKEN + "-extra"), ("TemplateBody", "other"), ("RoleARN", "other"),
                           ("page_key", PRIOR), ("page_key", "../index.html"), ("page_key", TARGET + "\n"),
                           ("page_key", "gee-com/" + "z" * 64 + ".html")):
            with self.subTest(key=key, value=value):
                self.reject(dict(self.request, **{key: value}))
        for version in ("$LATEST", "0"):
            self.context.function_version = version
            self.reject(self.request)
        self.cf.describe_stacks.assert_not_called()

    def test_rejects_stack_or_template_drift(self):
        for key, value in (("StackId", "other"), ("RoleARN", "unexpected"), ("StackStatus", "UPDATE_IN_PROGRESS")):
            with self.subTest(key=key), patch.dict(self.row, {key: value}):
                self.reject(self.request)
        for param in self.row["Parameters"]:
            if param["ParameterKey"] in {"KeyArn", "Website", "PageKey"}:
                with self.subTest(parameter=param["ParameterKey"]), patch.dict(param, ParameterValue="other"):
                    self.reject(self.request)
        with patch.dict(self.row, Parameters=self.row["Parameters"][:-1]):
            self.reject(self.request)
        self.cf.get_template.return_value = {"TemplateBody": SITE + "\n"}
        self.reject(self.request)
        self.s3.get_object.assert_not_called()

    def test_rejects_concurrent_switch(self):
        self.cf.describe_stacks.side_effect = [
            {"Stacks": [self.row]}, {"Stacks": [dict(self.row, LastUpdatedTime="changed")]}]
        self.reject(self.request)
        self.s3.get_object.assert_called_once()

    def test_rejects_unverified_object(self):
        for key, value in (("ContentType", "text/plain"), ("ContentLength", 0), ("ContentLength", len(PAGE) + 1),
                           ("VersionId", "null"), ("SSEKMSKeyId", "wrong"), ("ServerSideEncryption", "AES256"),
                           ("ContentEncoding", "gzip")):
            with self.subTest(key=key), patch.dict(self.obj, {key: value}):
                self.reject(self.request)
        self.reject(dict(self.request, page_key="gee-com/" + "f" * 64 + ".html"))


if __name__ == "__main__":
    unittest.main()
