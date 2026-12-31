"""Exercise an immutable web release in one private S3 stage. No public HTTP or writes."""
from concurrent.futures import ThreadPoolExecutor
from contextlib import closing
from math import ceil
import re
from threading import Event, Lock
from time import monotonic, sleep


LIMITS = {"index.html": 5 * 1024**2, "style.css": 1024**2,
          "Project-G.svg": 256 * 1024, "gee-com.html": 8 * 1024**2}
SPACING = 0.251  # Keep even rolling one-second windows below five starts.
MAX_READ_MS = 10_000
P95_MS = 5_000


def _validate(stage, client, bucket, prefix, files):
    match = re.fullmatch(r"project-gee-web-([0-9]{12})-(alpha|gamma)", bucket)
    if not match or match[2] != stage:
        raise ValueError("Wrong stage or bucket.")
    if not re.fullmatch(r"releases/[0-9a-f]{40}/[0-9a-f]{64}/", prefix):
        raise ValueError("An immutable release prefix is required.")
    if (set(files) != LIMITS.keys() or any(
            not isinstance(files[name], bytes) or not 0 < len(files[name]) <= limit
            for name, limit in LIMITS.items())):
        raise ValueError("Expected four bounded public assets.")
    # An SDK retry would bypass the request budget. Tests also use small in-memory clients.
    config = getattr(getattr(client, "meta", None), "config", None)
    if config is not None and (config.retries or {}).get("total_max_attempts") != 1:
        raise ValueError("Set S3 total_max_attempts to 1 for stage checks.")
    return match[1]


def _integration(files):
    # The readback bytes are identical. Check the object references and page splitting
    # used by the public route handlers without running any scripts or following links.
    home, patient = files["index.html"], files["gee-com.html"]
    if not (b'href="/style.css"' in home and b'href="/Project-G.svg"' in home
            and b"{" in files["style.css"] and b"}" in files["style.css"]
            and b"<svg" in files["Project-G.svg"] and b"</svg>" in files["Project-G.svg"]
            and patient.count(b"<!--GEE_ESSAY-->") == 1 and patient.count(b"<!--GEE_PAGE-->") == 4
            and b"GEE_NONCE" in patient):
        raise ValueError("Public page or asset integration failed.")


def exercise(stage, client, bucket, prefix, files, *, readback=None):
    """Check four objects on Alpha or six passes over the same four on Gamma.

    Use regional, short-lived stage credentials and a client with bounded network
    timeouts and no retries. Latencies include the body read, excluding pacing.
    """
    owner = _validate(stage, client, bucket, prefix, files)
    started = monotonic()
    next_start = started
    gate, failed = Lock(), Event()

    def read(name, capture=False):
        nonlocal next_start
        expected = files[name]
        with gate:
            if stage == "gamma":
                pause = next_start - monotonic()
                if pause > 0:
                    sleep(pause)
            if failed.is_set():
                raise RuntimeError("Stage exercise stopped.")
            start = monotonic()
            next_start = start + SPACING
        try:
            response = client.get_object(Bucket=bucket, Key=prefix + name, ExpectedBucketOwner=owner)
            with closing(response["Body"]) as body:
                if (response.get("ServerSideEncryption") != "AES256"
                        or response.get("ContentLength") != len(expected)
                        or (received := body.read(len(expected) + 1)) != expected):
                    raise ValueError("Invalid readback.")
                if capture and readback is not None:
                    readback[name] = received
            elapsed = ceil((monotonic() - start) * 1000)
            if elapsed > MAX_READ_MS:
                raise TimeoutError("Stage read exceeded maximum latency.")
            return elapsed
        except Exception:
            failed.set()
            # SDK errors can contain object identifiers or request details.
            raise RuntimeError("Stage read failed, differed or exceeded maximum latency.") from None

    times = [read(name, capture=True) for name in LIMITS]
    _integration(files)
    if stage == "gamma":
        # The four integration reads count towards the 24-request budget.
        with ThreadPoolExecutor(max_workers=3) as pool:
            times.extend(pool.map(read, list(LIMITS) * 5))
    p95 = sorted(times)[ceil(0.95 * len(times)) - 1]
    if p95 > P95_MS:
        raise RuntimeError("Stage read p95 exceeded five seconds.")
    return {"assets": len(files), "requests": len(times), "failed": 0,
            "bytes": sum(map(len, files.values())) * (len(times) // len(files)),
            "p95_ms": p95, "max_ms": max(times),
            "elapsed_ms": ceil((monotonic() - started) * 1000)}
