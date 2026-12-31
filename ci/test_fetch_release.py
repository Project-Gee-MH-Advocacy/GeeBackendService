"""Offline tests. The gh process is replaced with fixed API responses."""
from contextlib import redirect_stderr, redirect_stdout
import hashlib
import io
import json
import os
from pathlib import Path
import stat
import subprocess
import tempfile
import unittest
from unittest.mock import patch
import warnings
import zipfile

import fetch_release as release


SHA = "b" * 40
NAME = f"verified-{SHA}-2"
FILES = sorted(release.OUTPUTS)


class ReleaseTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.output = Path(temp.name) / "verified"
        self.run_info = dict(id=18, run_attempt=2, event="push", path=release.WORKFLOW,
                             head_sha=SHA, head_branch="main", status="completed",
                             conclusion="success", head_repository=dict(id=41),
                             repository=dict(id=41, full_name=release.REPOSITORY, private=True))
        self.source = dict(id=18, head_sha=SHA, head_branch="main",
                           head_repository_id=41, repository_id=41)
        self.item = dict(id=87, expired=False, name=NAME, workflow_run=self.source)
        self.listing = dict(total_count=1, artifacts=[self.item])
        self.archive(FILES)
        self.calls = []
        self.start = self.enterContext(patch("fetch_release.subprocess.run", side_effect=self.fake))

    def archive(self, names, empty=False, link=False):
        stream = io.BytesIO()
        with zipfile.ZipFile(stream, "w", zipfile.ZIP_DEFLATED) as z:
            for i, name in enumerate(names):
                info = zipfile.ZipInfo(name)
                if link and not i:
                    info.external_attr = (stat.S_IFLNK | 0o777) << 16
                z.writestr(info, b"" if empty and not i else name.encode(), zipfile.ZIP_DEFLATED)
        self.blob = stream.getvalue()
        self.item.update(size_in_bytes=len(self.blob),
                         digest="sha256:" + hashlib.sha256(self.blob).hexdigest())

    def fake(self, cmd, *, stdout, stderr, **kwargs):
        self.assertEqual(cmd[:-1], ["gh", "api", "--hostname", "github.com", "--method", "GET"])
        self.assertEqual(stderr, subprocess.DEVNULL)
        prefix = f"repos/{release.REPOSITORY}/actions/"
        self.assertTrue(cmd[-1].startswith(prefix))
        endpoint = cmd[-1][len(prefix):]
        self.calls.append(endpoint)
        if endpoint == "artifacts/87/zip":
            stdout.write(self.blob)
        elif endpoint == "runs/18":
            stdout.write(json.dumps(self.run_info).encode())
        elif endpoint == f"runs/18/artifacts?name={NAME}":
            stdout.write(json.dumps(self.listing).encode())
        else:
            self.fail("Unexpected gh endpoint")

    def rejected(self, **overrides):
        args = dict(sha=SHA, run_id=18, output=self.output, artifact_id=87)
        with self.assertRaises(release.Refused):
            release.fetch(**{**args, **overrides})
        self.assertFalse(os.path.lexists(self.output))
        self.assertEqual(list(self.output.parent.iterdir()), [])

    def test_exact_success(self):
        result = release.fetch(SHA, 18, self.output)
        self.assertEqual(result, (87, 2, self.item["digest"]))
        self.assertEqual(self.calls.count("runs/18"), 2)
        self.assertEqual(sorted(p.name for p in self.output.iterdir()), FILES)
        self.assertEqual(stat.S_IMODE(self.output.stat().st_mode), 0o700)
        for path in self.output.iterdir():
            self.assertEqual(path.read_bytes(), path.name.encode())
            self.assertEqual(stat.S_IMODE(path.stat().st_mode), 0o600)

    def test_bad_ids_and_revision(self):
        for changes in (dict(sha="main"), dict(sha=SHA[:7]), dict(run_id=-1), dict(artifact_id=0)):
            self.rejected(**changes)
        self.start.assert_not_called()
        self.rejected(artifact_id=88)

    def test_wrong_run_or_artifact(self):
        cases = [
            (self.run_info, dict(id=19, run_attempt=0, event="pull_request", head_branch="feature",
                                 head_sha="f"*40, path=".github/workflows/other.yml",
                                 status="in_progress", conclusion="failure")),
            (self.run_info["repository"], dict(private=False, full_name="other/repo")),
            (self.run_info["head_repository"], dict(id=42)),
            (self.listing, dict(total_count=0, artifacts=[self.item, self.item])),
            (self.item, dict(id=88, name=f"verified-{SHA}-1", expired=True, digest="",
                             size_in_bytes=release.MAX_ARCHIVE+1)),
            (self.source, dict(id=19, head_sha="a"*40, head_branch="other",
                               repository_id=1, head_repository_id=2)),
        ]
        for record, mutations in cases:
            for key, value in mutations.items():
                with self.subTest(key=key), patch.dict(record, {key: value}):
                    self.rejected()
        self.assertNotIn("artifacts/87/zip", self.calls)

    def test_integrity_limits_and_corruption(self):
        for field, value in (("digest", "sha256:" + "0"*64), ("size_in_bytes", 13)):
            with patch.dict(self.item, {field: value}):
                self.rejected()
        with patch.object(release, "MAX_OUTPUT", 8):
            self.rejected()
        self.blob = b"invalid zip"
        self.item.update(size_in_bytes=len(self.blob),
                         digest="sha256:" + hashlib.sha256(self.blob).hexdigest())
        with self.assertRaises(zipfile.BadZipFile):
            release.fetch(SHA, 18, self.output)
        self.assertFalse(self.output.exists())

    def test_paths_and_types(self):
        for invalid in ("../escape", "/unexpected", "folder/name", "dir\\name", "hidden", FILES[1]):
            with self.subTest(name=invalid), warnings.catch_warnings():
                warnings.simplefilter("ignore", UserWarning)
                self.archive([invalid] + FILES[1:])
                self.rejected()
        for files, opts in ((FILES[:-1], {}), (FILES+["extra"], {}), (FILES, dict(empty=True)),
                            (FILES, dict(link=True))):
            self.archive(files, **opts)
            self.rejected()

    def test_rerun_during_download(self):
        def rerun(*args, **kwargs):
            self.fake(*args, **kwargs)
            if self.calls[-1].endswith("/zip"):
                self.run_info["run_attempt"] = 3
        self.start.side_effect = rerun
        self.rejected()

    def test_existing_destination_and_dangling_symlink(self):
        self.output.mkdir()
        with self.assertRaises(release.Refused):
            release.fetch(SHA, 18, self.output)
        self.output.rmdir()
        self.output.symlink_to("missing")
        with self.assertRaises(release.Refused):
            release.fetch(SHA, 18, self.output)
        self.start.assert_not_called()

    def test_cli_hides_diagnostics(self):
        self.start.side_effect = subprocess.CalledProcessError(1, "gh", stderr=b"private-marker")
        combined = io.StringIO()
        with redirect_stderr(combined), redirect_stdout(combined):
            code = release.main(["--sha", SHA, "--run-id", "18", "--output", str(self.output)])
        self.assertEqual(code, 1)
        self.assertNotIn("private-marker", combined.getvalue())


if __name__ == "__main__":
    unittest.main()
