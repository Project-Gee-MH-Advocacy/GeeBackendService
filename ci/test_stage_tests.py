"""Local checks for read limits, content verification and pacing. No AWS session."""
from collections import Counter
import io
import threading
import time
from types import SimpleNamespace
import unittest
from unittest.mock import patch

import stage_tests as stage


OWNER = "123456789012"
BUCKET = "project-gee-web-" + OWNER + "-"
PREFIX = "releases/" + "a" * 40 + "/" + "b" * 64 + "/"
FILES = {"index.html": b'<link href="/style.css"><link href="/Project-G.svg">',
         "gee-com.html": b"GEE_NONCE" + b"<!--GEE_PAGE-->" * 4 + b"<!--GEE_ESSAY-->",
         "Project-G.svg": b"<svg></svg>", "style.css": b"body{color:blue}"}


class Body(io.BytesIO):
    def read(self, n=-1):
        if n != len(self.getvalue()) + 1:
            raise AssertionError("Expected bounded read")
        return super().read(n)


class Storage:
    def __init__(self, assets=FILES):
        self.assets = assets
        self.calls = []
        self.bodies = []
        self.patch = {}
        self.lock = threading.Lock()
        self.active = self.peak = 0
        self.meta = SimpleNamespace(config=SimpleNamespace(retries={"total_max_attempts": 1}))

    def get_object(self, *, Bucket, Key, ExpectedBucketOwner):
        with self.lock:
            self.calls.append((time.monotonic(), Bucket, Key, ExpectedBucketOwner))
            self.active += 1
            self.peak = max(self.peak, self.active)
        try:
            if Bucket.endswith("gamma") and 5 <= len(self.calls) <= 8:
                time.sleep(0.66)
            data = self.assets[Key.removeprefix(PREFIX)]
            body = Body(data)
            self.bodies.append(body)
            return {"Body": body, "ContentLength": len(data), "ServerSideEncryption": "AES256",
                    **self.patch}
        finally:
            with self.lock:
                self.active -= 1


class StageChecks(unittest.TestCase):
    def test_alpha_four_reads_and_numeric_report(self):
        client = Storage()
        result = stage.exercise("alpha", client, BUCKET + "alpha", PREFIX, FILES)
        self.assertEqual(result["requests"], 4)
        self.assertEqual(result["assets"], 4)
        self.assertEqual(result["failed"], 0)
        self.assertEqual(result["bytes"], sum(map(len, FILES.values())))
        self.assertEqual(len(client.calls), 4)
        self.assertTrue(all(type(value) is int and value >= 0 for value in result.values()))
        self.assertTrue(all(body.closed for body in client.bodies))

    def test_gamma_request_count_concurrency_and_rate(self):
        client = Storage()
        result = stage.exercise("gamma", client, BUCKET + "gamma", PREFIX, FILES)
        self.assertEqual(result["requests"], 24)
        self.assertEqual(len(client.calls), 24)
        self.assertLessEqual(client.peak, 3)
        self.assertEqual(result["bytes"], sum(map(len, FILES.values())) * 6)
        expected = Counter({(BUCKET + "gamma", PREFIX + name, OWNER): 6 for name in FILES})
        self.assertEqual(Counter(call[1:] for call in client.calls), expected)
        starts = [call[0] for call in client.calls]
        self.assertTrue(all(b - a >= 1 for a, b in zip(starts, starts[4:])))
        self.assertTrue(all(body.closed for body in client.bodies))

    def test_no_get_for_bad_targets_retries_or_payload(self):
        client = Storage()
        for name, bucket, prefix in (
            ("prod", BUCKET + "prod", PREFIX), ("alpha", BUCKET + "gamma", PREFIX),
            ("alpha", "project-gee-web-1-alpha", PREFIX),
            ("gamma", BUCKET + "gamma", PREFIX + "../"), ("alpha", BUCKET + "alpha", "latest/"),
        ):
            with self.assertRaises(ValueError):
                stage.exercise(name, client, bucket, prefix, FILES)
        for bad in ({}, dict(FILES, extra=b"data"), FILES | {"style.css": b""},
                    FILES | {"Project-G.svg": b"x" * (stage.LIMITS["Project-G.svg"] + 1)}):
            with self.assertRaises(ValueError):
                stage.exercise("alpha", client, BUCKET + "alpha", PREFIX, bad)
        client.meta.config.retries["total_max_attempts"] = 2
        with self.assertRaises(ValueError):
            stage.exercise("alpha", client, BUCKET + "alpha", PREFIX, FILES)
        self.assertFalse(client.calls)

    def test_wrong_bytes_metadata_and_read_errors(self):
        for props in ({"ContentLength": 0}, {"ServerSideEncryption": "aws:kms"}, {}):
            client = Storage(FILES if props else FILES | {"style.css": b"body{color:grey}"})
            client.patch = props
            with self.assertRaises(RuntimeError):
                stage.exercise("alpha", client, BUCKET + "alpha", PREFIX, FILES)
            self.assertTrue(all(body.closed for body in client.bodies))
        with patch.object(Storage, "get_object", side_effect=OSError("private response")) as get:
            with self.assertRaises(RuntimeError) as exc:
                stage.exercise("gamma", Storage(), BUCKET + "gamma", PREFIX, FILES)
            self.assertNotIn("private response", str(exc.exception))
            self.assertEqual(get.call_count, 1)

    def test_integration_and_latency_failures(self):
        broken = FILES | {"index.html": b"<html></html>"}
        with self.assertRaises(ValueError):
            stage.exercise("alpha", Storage(broken), BUCKET + "alpha", PREFIX, broken)
        for duration, message in ((6, "p95"), (11, "maximum")):
            with patch.object(stage, "monotonic", side_effect=[0, 0] + [duration] * 10):
                with self.assertRaisesRegex(RuntimeError, message):
                    stage.exercise("alpha", Storage(), BUCKET + "alpha", PREFIX, FILES)


if __name__ == "__main__":
    unittest.main()
