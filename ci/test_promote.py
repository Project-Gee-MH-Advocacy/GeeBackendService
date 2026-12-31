"""Offline tests of stage isolation, promotion gates and immutable readbacks."""
import hashlib
import os
from pathlib import Path
from tempfile import TemporaryDirectory
from types import SimpleNamespace
import unittest
from unittest.mock import Mock, patch
import sys
import types

import promote as p


class PromotionTests(unittest.TestCase):
    sha = "a" * 40
    digest = "sha256:" + "b" * 64

    def test_prefix_rejects_partial_or_unsafe_identity(self):
        self.assertEqual(p.asset_key(self.sha, self.digest), f"releases/{self.sha}/{'b' * 64}/")
        for sha, digest in [(self.sha[:9], self.digest), (self.sha, "sha256:../"), ("../", self.digest)]:
            with self.assertRaises(RuntimeError):
                p.asset_key(sha, digest)

    def test_digest_cannot_change_between_jobs(self):
        with patch.object(p, "fetch", return_value=(1, 1, self.digest)):
            with self.assertRaisesRegex(RuntimeError, "Artifact changed"):
                p.get_archive(SimpleNamespace(sha=self.sha, folder=None, run=2, digest="sha256:" + "3" * 64))

    def test_test_role_cannot_publish(self):
        with self.assertRaises(RuntimeError):
            p.deploy_stage(Mock(), "prod", {}, self.sha, self.digest, None)

    def test_stage_write_scope_and_isolation(self):
        account = "000000000001"
        session = Mock(region_name=p.REGION)
        sts, s3 = Mock(), Mock()
        sts.get_caller_identity.return_value = {"Account": account}
        session.client.side_effect = lambda service, **kw: {"s3": s3, "sts": sts}[service]
        files = {name: name.encode() for name in p.MIME}
        conf = types.ModuleType("botocore.config")
        conf.Config = Mock()
        def checked(stage, client, bucket, prefix, selected, *, readback):
            self.assertEqual(bucket, f"project-gee-web-{account}-alpha")
            self.assertEqual(selected, files)
            readback.update(files)
            return {"requests": 4}
        with TemporaryDirectory() as tmp, patch.object(p, "exercise", side_effect=checked), \
             patch.object(p, "ACCOUNT_HASH", hashlib.sha256(account.encode()).hexdigest()), \
             patch.dict(sys.modules, {"botocore.config": conf}), patch.object(p, "receipt"):
            path = Path(tmp) / "site"
            p.deploy_stage(session, "alpha", files, self.sha, self.digest, path)
            self.assertEqual({f.name: f.read_bytes() for f in path.iterdir()}, files)
            self.assertEqual(s3.put_object.call_count, 4)
            for call in s3.put_object.call_args_list:
                self.assertEqual(call.kwargs["IfNoneMatch"], "*")
                self.assertEqual(call.kwargs["ServerSideEncryption"], "AES256")
                self.assertTrue(call.kwargs["Key"].startswith(p.asset_key(self.sha, self.digest)))
                self.assertEqual(call.kwargs["ExpectedBucketOwner"], account)
            s3.put_object.side_effect = PermissionError()
            with self.assertRaises(PermissionError):
                p.deploy_stage(session, "alpha", files, self.sha, self.digest, path)

    def test_only_explicit_dispatch_can_publish(self):
        args = SimpleNamespace(stage="prod", digest=self.digest, sha=self.sha, scope="both", folder=None)
        env = dict(GITHUB_SHA=self.sha, GITHUB_REF="refs/heads/main", GITHUB_RUN_ATTEMPT="1",
                   GITHUB_REPOSITORY="Project-Gee-MH-Advocacy/GeePrivateBackend",
                   RELEASE_APPROVAL="PUBLISH " + self.sha, GITHUB_EVENT_NAME="workflow_dispatch")
        with patch.dict(os.environ, env, clear=True), patch.dict(sys.modules, {"boto3": Mock()}), \
             patch.object(p, "read_package", return_value=({}, "a"*16)), patch.object(p, "validate"), \
             patch.object(p, "plan", return_value={}), patch.object(p, "apply") as apply, patch.object(p, "receipt"):
            for overrides in [dict(GITHUB_RUN_ATTEMPT="2"), dict(GITHUB_EVENT_NAME="workflow_run"),
                              dict(GITHUB_REF="refs/heads/test"), dict(RELEASE_APPROVAL=""),
                              dict(GITHUB_SHA="a"*39+"b"), dict(GITHUB_REPOSITORY="fork/project")]:
                with patch.dict(os.environ, overrides), self.assertRaises(RuntimeError):
                    p.run(args)
            apply.assert_not_called()
            p.run(args)
            apply.assert_called_once()


if __name__ == "__main__":
    unittest.main()
