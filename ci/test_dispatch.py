"""Use a stub for every GitHub CLI invocation, including workflow dispatch."""
from contextlib import redirect_stderr, redirect_stdout
from io import StringIO
import json
import subprocess
import unittest
from unittest.mock import patch

import dispatch


SHA = "a" * 40
REPO = dispatch.REPOSITORY
REPO_ID = 1519397221


class DispatchTests(unittest.TestCase):
    def setUp(self):
        self.refs = [SHA, SHA]
        self.run = dict(id=123, head_sha=SHA, run_attempt=2, path=dispatch.WORKFLOW,
                        event="push", status="completed", conclusion="success", head_branch="main",
                        repository=dict(full_name=REPO, id=REPO_ID, private=True),
                        head_repository=dict(id=REPO_ID))
        source = dict(id=123, head_branch="main", head_sha=SHA, repository_id=REPO_ID,
                      head_repository_id=REPO_ID)
        self.item = dict(name=f"verified-{SHA}-2", id=85, expired=False, workflow_run=source,
                         size_in_bytes=5000, digest="sha256:" + "d" * 64)
        self.listing = dict(total_count=1, workflow_runs=[{"id": 123}])
        self.calls = []
        self.dispatches = []
        self.gh = self.enterContext(patch("subprocess.run", side_effect=self.command))

    def command(self, cmd, *, stdout, **kwargs):
        self.calls.append(cmd)
        self.assertEqual(kwargs["stdin"], subprocess.DEVNULL)
        if cmd[1] == "workflow":
            self.assertEqual(kwargs["env"]["GH_HOST"], "github.com")
            self.dispatches.append(cmd)
            return subprocess.CompletedProcess(cmd, 0)
        self.assertEqual(cmd[:-1], ["gh", "api", "--hostname", "github.com", "--method", "GET"])
        base = f"repos/{REPO}/"
        self.assertTrue(cmd[-1].startswith(base))
        route = cmd[-1][len(base):]
        if route == "git/ref/heads/main":
            ref = {"ref": "refs/heads/main", "object": {"type": "commit", "sha": self.refs.pop(0)}}
            return subprocess.CompletedProcess(cmd, 0, stdout=json.dumps(ref).encode())
        payload = {
            f"actions/workflows/local-development.yml/runs?branch=main&event=push&head_sha={SHA}&per_page=1":
                self.listing,
            "actions/runs/123": self.run,
            f"actions/runs/123/artifacts?name=verified-{SHA}-2": {"artifacts": [self.item], "total_count": 1},
        }
        self.assertIn(route, payload)
        stdout.write(json.dumps(payload[route]).encode())
        return subprocess.CompletedProcess(cmd, 0)

    def invoke(self, *args, scope="patient"):
        self.output = StringIO()
        with redirect_stdout(self.output), redirect_stderr(self.output):
            return dispatch.main(list(args), scope=scope)

    def test_read_only_and_offline(self):
        self.assertEqual(self.invoke("--offline"), 0)
        self.gh.assert_not_called()
        self.assertEqual(self.invoke(), 0)
        self.assertIn(SHA, self.output.getvalue())
        self.assertEqual(self.invoke("--check", "--sha", SHA), 0)
        self.assertEqual(len(self.calls), 8)
        self.assertFalse(self.dispatches)

    def test_single_explicit_publication(self):
        self.assertEqual(self.invoke("--publish", "--sha", SHA, scope="kb"), 0)
        self.assertEqual(self.dispatches, [[
            "gh", "workflow", "run", "verify-package.yml", "--repo", REPO, "--ref", "main",
            "-f", "run_id=123", "-f", "scope=kb", "-f", "approval=PUBLISH " + SHA]])

    def test_manual_staging_has_no_production_approval(self):
        self.assertEqual(self.invoke("--scope", "both", "--stage", scope=None), 0)
        self.assertEqual(len(self.dispatches), 1)
        self.assertEqual(self.dispatches[0][-4:], ["-f", "scope=both", "-f", "approval="])

    def test_rejects_unrecognized_incomplete_and_contradictory_flags(self):
        for args in (["--pub", "--sha", SHA], ["--publish"], ["--publish", "--sha", "a" * 8],
                     ["--check", "--publish", "--sha", SHA], ["--stage", "--offline"],
                     ["--scope", "founder"], ["--sha", SHA, "--sha=" + SHA],
                     ["--publish", "--sha", SHA, "--stage"], ["--local"], ["--export-ci"]):
            with self.subTest(args=args), self.assertRaises(SystemExit) as ex:
                self.invoke(*args)
            self.assertEqual(ex.exception.code, 2)
        self.gh.assert_not_called()

    def test_stale_sha_or_changed_branch_cannot_publish(self):
        self.refs = [SHA, SHA, "b" * 40]
        self.assertEqual(self.invoke("--publish", "--sha", "b" * 40), 1)
        self.assertEqual(self.invoke("--publish", "--sha", SHA), 1)
        self.assertFalse(self.dispatches)

    def test_wrong_repository_run_or_artifact_never_dispatches(self):
        for obj, key, value in (
            (self.listing, "total_count", 2), (self.run, "status", "queued"),
            (self.run, "path", "other.yml"), (self.run, "head_sha", "b" * 40),
            (self.run, "event", "pull_request"), (self.run["repository"], "private", False),
            (self.item, "expired", True), (self.item, "name", "verified-wrong"),
            (self.item, "digest", None), (self.item["workflow_run"], "id", 321),
        ):
            self.refs = [SHA, SHA]
            with self.subTest(key=key), patch.dict(obj, {key: value}):
                self.assertEqual(self.invoke("--stage"), 1)
        self.assertFalse(self.dispatches)

    def test_missing_gh_points_to_workflow(self):
        self.gh.side_effect = FileNotFoundError()
        self.assertEqual(self.invoke(), 1)
        self.assertIn(dispatch.URL, self.output.getvalue())
        self.assertIn("GitHub CLI", self.output.getvalue())
        self.assertFalse(self.dispatches)


if __name__ == "__main__":
    unittest.main()
