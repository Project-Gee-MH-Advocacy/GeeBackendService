"""Fetch three fixed public files and run the release monitor offline."""
from http.client import HTTPException, HTTPSConnection
import json
import math
import os
from pathlib import Path
import subprocess
import sys
import tempfile

HOST = "gabrielisntcrazy.com"
FILES = (
    ("/landing", "index.html", "text/html", 4 * 1024 * 1024),
    ("/style.css", "style.css", "text/css", 1024 * 1024),
    ("/Project-G.svg", "Project-G.svg", "image/svg+xml", 256 * 1024),
)
MONITOR = Path(__file__).resolve().parents[1] / "outputs/AWS/prod/gateway/monitor.py"
COUNTS = {"Answers", "CorrectAnswer", "WrongAnswer", "UngradedAnswer", "Friction",
          "SlowAnswer", "UnexpectedRecovery", "HighConfidenceWrong", "LowConfidence", "GatewayFailure"}


def fetch(route, mime, limit):
    # HTTPSConnection does not follow redirects or forward cookies. Regional.yml
    # treats prefetch as a preview and omits page-load increments and diagnostics.
    client = HTTPSConnection(HOST, timeout=25)
    try:
        client.request("GET", route, headers={
            "User-Agent": "ProjectGee-PublicPreview/1.0",
            "Accept": mime, "Accept-Encoding": "identity", "Purpose": "prefetch",
            "Sec-Purpose": "prefetch", "DNT": "1", "Sec-GPC": "1",
        })
        response = client.getresponse()
        if response.status != 200 or response.headers.get_content_type() != mime:
            raise ValueError("Unexpected HTTP response")
        body = response.read(limit + 1)
        if not body.strip() or len(body) > limit or response.length not in (0, None):
            raise ValueError("Unexpected response size")
        if route == "/landing" and (b"gee-launch" not in body or b"/statistics/health" in body):
            raise ValueError("Missing preview or unexpected diagnostics")
        return body
    finally:
        client.close()


def validate(data):
    if type(data) is not dict or set(data) != COUNTS | {"Confidence", "ReplyLatency"}:
        raise ValueError("Incomplete preview metrics")
    for key, value in data.items():
        if key in COUNTS:
            if type(value) is not int or not 0 <= value <= 28:
                raise ValueError("Invalid preview count")
        elif type(value) not in (int, float) or not math.isfinite(value) or not 0 <= value <= (100 if key == "Confidence" else 60000):
            raise ValueError("Invalid preview measurement")
    if data["Answers"] != 28 or sum(data[k] for k in ("CorrectAnswer", "WrongAnswer", "UngradedAnswer")) != 28:
        raise ValueError("Expected 14 replies at each of two widths")


def measure(folder):
    # Keep CI credentials, job control files and cloud settings out of the browser process.
    env = {k: os.environ[k] for k in ("PATH", "HOME", "NODE_PATH", "LANG") if k in os.environ}
    env["CI"] = "true"
    checked = subprocess.run([sys.executable, "-B", str(MONITOR), str(folder)],
                             env=env, timeout=165, capture_output=True)
    metrics = json.loads(checked.stdout)
    validate(metrics)
    passed = (checked.returncode == 0 and metrics["GatewayFailure"] == 0 and
              metrics["WrongAnswer"] == 0 and metrics["CorrectAnswer"] == 26 and
              metrics["UngradedAnswer"] == 2 and metrics["UnexpectedRecovery"] == 0)
    return metrics, passed


def main():
    directory = Path(os.environ["RUNNER_TEMP"])
    result, passed = {"GatewayFailure": 1}, False
    stage = "Creating a temporary preview directory"
    try:
        with tempfile.TemporaryDirectory(dir=directory) as name:
            preview = Path(name)
            for route, filename, mime, limit in FILES:
                stage = "Fetching " + route
                (preview / filename).write_bytes(fetch(route, mime, limit))
            stage = "Checking 14 fixed exchanges at 390 and 1280 pixels"
            result, passed = measure(preview)
    except (HTTPException, OSError, ValueError, subprocess.SubprocessError, ArithmeticError) as error:
        print(f"::error::{stage} failed ({type(error).__name__}).")
    payload = json.dumps(result, sort_keys=True, allow_nan=False)
    (directory / "production-preview.json").write_text(payload + "\n")
    print(payload)
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as summary:
        summary.write("## Public preview " + ("passed" if passed else "failed") + "\n\n")
        summary.write(stage + "\n\n| Metric | Value |\n| --- | ---: |\n")
        for key, value in sorted(result.items()):
            summary.write(f"| {key} | {value} |\n")
        summary.write("\nOnly the three public assets are retrieved. Questions run offline. "
                      "Latency measures local browser replies.\n")
    return 0 if passed else 1


if __name__ == "__main__":
    sys.exit(main())
