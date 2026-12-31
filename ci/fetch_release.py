"""Fetch a reviewed private main push by GitHub SHA and run ID. Never deploy."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import stat
import subprocess
import sys
import tempfile
import zipfile
import zlib


REPOSITORY = "Project-Gee-MH-Advocacy/GeePrivateBackend"
WORKFLOW = ".github/workflows/local-development.yml"
OUTPUTS = frozenset({
    "gee-contract-results.json", "gee-guidance-results.json",
    "identity-ready.yml", "identity-dev.yml", "workers.zip", "public.zip",
    "gee-com.html", "gee-answer.json", "public-monitor.json",
})
MAX_ARCHIVE = 128 * 1024 * 1024
MAX_OUTPUT = 256 * 1024 * 1024


class Refused(Exception):
    pass


def require(condition, message):
    if not condition:
        raise Refused(message)


def positive(value):
    return type(value) is int and value > 0


def gh(endpoint, stream):
    # No shell, interactive prompts, credential output or server error bodies.
    subprocess.run(
        ["gh", "api", "--hostname", "github.com", "--method", "GET",
         f"repos/{REPOSITORY}/actions/{endpoint}"],
        stdin=subprocess.DEVNULL, stdout=stream, stderr=subprocess.DEVNULL,
        env={**os.environ, "GH_PROMPT_DISABLED": "1", "GH_NO_UPDATE_NOTIFIER": "1"},
        timeout=180, check=True,
    )
    stream.seek(0)


def metadata(endpoint):
    with tempfile.TemporaryFile() as stream:
        gh(endpoint, stream)
        data = stream.read(8 * 1024 * 1024 + 1)
        require(len(data) <= 8 * 1024 * 1024, "Oversized metadata response.")
        return json.loads(data)


def check_run(sha, run_id):
    run = metadata(f"runs/{run_id}")
    repo = run["repository"]
    require(repo["full_name"] == REPOSITORY and repo["private"] is True
            and positive(repo["id"]) and run["head_repository"]["id"] == repo["id"],
            "Unexpected source repository.")
    require(run["id"] == run_id and run["path"] == WORKFLOW
            and run["event"] == "push" and run["head_branch"] == "main"
            and run["head_sha"] == sha and positive(run["run_attempt"]),
            "Expected the exact reviewed main push and workflow.")
    require(run["status"] == "completed" and run["conclusion"] == "success",
            "The full run must complete successfully.")
    return repo["id"], run["run_attempt"]


def select_artifact(sha, run_id, repo_id, attempt, artifact_id):
    name = f"verified-{sha}-{attempt}"
    result = metadata(f"runs/{run_id}/artifacts?name={name}")
    require(result["total_count"] == 1 and len(result["artifacts"]) == 1,
            "Expected one release artifact for this run attempt.")
    item = result["artifacts"][0]
    source = item["workflow_run"]
    require(source["id"] == run_id and source["repository_id"] == repo_id
            and source["head_repository_id"] == repo_id
            and source["head_branch"] == "main" and source["head_sha"] == sha,
            "Artifact does not belong to the requested push.")
    require(item["name"] == name and item["expired"] is False and positive(item["id"])
            and (artifact_id is None or item["id"] == artifact_id),
            "Unexpected or expired artifact.")
    require(positive(item["size_in_bytes"]) and item["size_in_bytes"] <= MAX_ARCHIVE
            and re.fullmatch(r"sha256:[0-9a-f]{64}", item["digest"]),
            "Invalid archive size or missing SHA-256 digest.")
    return item


def unpack(stream, stage):
    # Nested release packages stay opaque. Never use archive paths as destinations.
    with zipfile.ZipFile(stream) as archive:
        entries = archive.infolist()
        require(len(entries) == len(OUTPUTS)
                and {e.orig_filename for e in entries} == OUTPUTS
                and sum(e.file_size for e in entries) <= MAX_OUTPUT,
                "Expected exactly the nine named release files within size limits.")
        for entry in entries:
            require(entry.filename == entry.orig_filename and entry.file_size > 0
                    and stat.S_IFMT(entry.external_attr >> 16) in (0, stat.S_IFREG)
                    and not entry.external_attr & 0x10 and not entry.flag_bits & 1
                    and entry.compress_type in (zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED),
                    "Invalid release archive entry.")
            target = stage / entry.filename
            with archive.open(entry) as src, target.open("xb") as dst:
                shutil.copyfileobj(src, dst)
                require(dst.tell() == entry.file_size, "Truncated release file.")
            target.chmod(0o600)


def fetch(sha, run_id, output, artifact_id=None):
    require(re.fullmatch("[0-9a-f]{40}", sha) and positive(run_id)
            and (artifact_id is None or positive(artifact_id)), "Invalid GitHub SHA or ID.")
    output = Path(output)
    require(not os.path.lexists(output) and output.parent.is_dir(),
            "Use a new directory under an existing trusted parent.")
    repo_id, attempt = check_run(sha, run_id)
    item = select_artifact(sha, run_id, repo_id, attempt, artifact_id)
    with tempfile.TemporaryDirectory(dir=output.parent) as tmp:
        stage = Path(tmp)
        with tempfile.TemporaryFile(dir=stage) as stream:
            gh(f"artifacts/{item['id']}/zip", stream)
            require(os.fstat(stream.fileno()).st_size == item["size_in_bytes"]
                    and "sha256:" + hashlib.file_digest(stream, "sha256").hexdigest() == item["digest"],
                    "Downloaded archive size or SHA-256 mismatch.")
            stream.seek(0)
            unpack(stream, stage)
        require(check_run(sha, run_id) == (repo_id, attempt),
                "The run changed during download. Recheck the attempt.")
        output.mkdir(mode=0o700)
        try:
            for name in sorted(OUTPUTS):
                os.link(stage / name, output / name)
        except BaseException:
            shutil.rmtree(output)
            raise
    return item["id"], attempt, item["digest"]


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sha", required=True, help="Reviewed full GeePrivateBackend commit SHA")
    parser.add_argument("--run-id", required=True, type=int, help="GitHub Actions run ID")
    parser.add_argument("--artifact-id", type=int, help="Require this artifact ID as well")
    parser.add_argument("--output", required=True, type=Path, help="New private directory")
    args = parser.parse_args(argv)
    try:
        artifact, attempt, digest = fetch(args.sha, args.run_id, args.output, args.artifact_id)
    except Refused as exc:
        print(str(exc), file=sys.stderr)
        return 1
    except (OSError, subprocess.SubprocessError, ValueError, KeyError, TypeError,
            RuntimeError, zipfile.BadZipFile, zlib.error, EOFError):
        print("Fetch failed. Check gh authentication, read access, metadata and archive.", file=sys.stderr)
        return 1
    print(f"Verified {args.sha} run {args.run_id} attempt {attempt} artifact {artifact} {digest}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
