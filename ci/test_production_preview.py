"""Network-free controls for the production preview job."""
from email.message import Message
from io import StringIO
import json
import os
from pathlib import Path
from subprocess import CompletedProcess
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import production_preview as probe


def good():
    return dict.fromkeys(probe.COUNTS, 0) | dict(Answers=28, CorrectAnswer=26, UngradedAnswer=2,
                                                 Confidence=82.14, ReplyLatency=31.04)


class ProbeChecks(unittest.TestCase):
    @patch.object(probe, "HTTPSConnection")
    def test_rejects_redirects_diagnostics_and_malformed_pages(self, connection):
        client = connection.return_value
        response = client.getresponse.return_value
        response.length = 0
        response.headers = Message()
        response.headers["Content-Type"] = "text/html; charset=utf-8"
        response.status = 200
        response.read.return_value = b"gee-launch"
        self.assertEqual(probe.fetch("/landing", "text/html", 100), b"gee-launch")
        connection.assert_called_once_with(probe.HOST, timeout=25)
        self.assertEqual(client.request.call_args.args, ("GET", "/landing"))
        headers = client.request.call_args.kwargs["headers"]
        self.assertEqual(headers["sec-purpose".title()], "prefetch")
        self.assertEqual(headers["DNT"], "1")
        self.assertNotIn("Cookie", headers)
        self.assertNotIn("Authorization", headers)
        for status, body in ((302, b"gee-launch"), (200, b"gee-launch /statistics/health"),
                             (200, b""), (200, b"unavailable"), (200, b"gee-launch" * 20)):
            response.status = status
            response.read.return_value = body
            with self.assertRaises(ValueError):
                probe.fetch("/landing", "text/html", 100)
        with self.assertRaises(ValueError):
            probe.fetch("/Project-G.svg", "image/svg+xml", 100)

    @patch.object(probe.subprocess, "run")
    def test_full_monitor_contract(self, run):
        for overrides, code, passed in (({}, 0, True), ({}, 1, False),
                                         (dict(CorrectAnswer=25, WrongAnswer=1), 0, False),
                                         (dict(CorrectAnswer=28, UngradedAnswer=0), 0, False),
                                         (dict(UnexpectedRecovery=1), 0, False)):
            run.return_value = CompletedProcess([], code, json.dumps(good() | overrides))
            self.assertEqual(probe.measure("preview")[1], passed)
        for overrides in (dict(Answers=27), dict(CorrectAnswer=True),
                          dict(ReplyLatency=float("nan")), dict(question="must not be retained")):
            with self.assertRaises(ValueError):
                probe.validate(good() | overrides)

    @patch.object(probe, "measure", return_value=(good(), True))
    @patch.object(probe, "fetch", return_value=b"synthetic content")
    def test_only_three_files_and_numeric_output(self, fetch, measure):
        with TemporaryDirectory() as directory:
            path = Path(directory)
            with patch.dict(os.environ, RUNNER_TEMP=directory, GITHUB_STEP_SUMMARY=str(path / "summary")), \
                    patch("sys.stdout", new_callable=StringIO):
                self.assertEqual(probe.main(), 0)
                self.assertEqual([call.args[0] for call in fetch.call_args_list],
                                 ["/landing", "/style.css", "/Project-G.svg"])
                self.assertFalse(measure.call_args.args[0].exists())
                self.assertEqual(json.loads((path / "production-preview.json").read_text()), good())
                fetch.side_effect = ValueError("synthetic failure")
                self.assertNotEqual(probe.main(), 0)
                self.assertEqual(json.loads((path / "production-preview.json").read_text()), {"GatewayFailure": 1})


if __name__ == "__main__":
    unittest.main()
