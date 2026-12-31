"""Promote an exact private GitHub artifact. Website bytes are never rebuilt here."""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import sys

from fetch_release import fetch, Refused
from site_package import read_package
from site_targets import REGION, MIME, ACCOUNT_HASH, validate, plan, apply
from stage_tests import exercise


def require(ok, why):
    if not ok:
        raise RuntimeError(why)


def outputs(**items):
    if "GITHUB_OUTPUT" in os.environ:
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as f:
            for key, value in items.items():
                print(f"{key}={value}", file=f)


def receipt(data):
    print(json.dumps(data, sort_keys=True))
    if "GITHUB_STEP_SUMMARY" in os.environ:
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as f:
            print("\n```json", json.dumps(data, sort_keys=True, indent=2), "```", sep="\n", file=f)


def check_digest(digest):
    require(re.fullmatch(r"sha256:[0-9a-f]{64}", digest), "A verified SHA-256 digest is required.")


def get_archive(args):
    artifact, attempt, digest = fetch(args.sha, args.run, args.folder)
    check_digest(digest)
    if args.digest:
        require(args.digest == digest, "Artifact changed since the previous stage.")
    files, answer = read_package(args.folder, "both")
    validate(files, args.sha, answer)
    receipt(dict(revision=args.sha, run=args.run, attempt=attempt, artifact=artifact,
                 sha256=digest, assets=sorted(files)))
    outputs(digest=digest)


def asset_key(sha, digest):
    check_digest(digest)
    require(re.fullmatch("[a-f0-9]{40}", sha), "Invalid source commit.")
    return f"releases/{sha}/{digest[7:]}/"


def deploy_stage(session, stage, files, sha, digest, folder):
    require(stage in ("alpha", "gamma"), "Unknown test stage.")
    require(session.region_name == REGION, "Unexpected AWS region.")
    require(set(files) == set(MIME), "Unexpected staged files.")
    account = session.client("sts").get_caller_identity()["Account"]
    require(hashlib.sha256(account.encode()).hexdigest() == ACCOUNT_HASH, "Wrong AWS account.")
    bucket = f"project-gee-web-{account}-{stage}"
    prefix = asset_key(sha, digest)
    from botocore.config import Config
    s3 = session.client("s3", config=Config(retries={"total_max_attempts": 1},
                                            connect_timeout=3, read_timeout=8))
    for name, data in files.items():
        try:
            s3.put_object(Bucket=bucket, Key=prefix + name, Body=data, ContentType=MIME[name],
                          ChecksumAlgorithm="SHA256", ServerSideEncryption="AES256",
                          IfNoneMatch="*", ExpectedBucketOwner=account)
        except Exception as exc:
            if getattr(exc, "response", {}).get("ResponseMetadata", {}).get("HTTPStatusCode") != 412:
                raise
            # A retry is safe only when the full immutable payload still matches.
    returned = {}
    report = exercise(stage, s3, bucket, prefix, files, readback=returned)
    require(files == returned, "Stage readback mismatch.")
    folder.mkdir(mode=0o700)
    for name, data in returned.items():
        (folder / name).write_bytes(data)
    receipt(dict(stage=stage, revision=sha, digest=digest, checks=report))


def run(args):
    if args.stage == "fetch":
        get_archive(args)
        return
    check_digest(args.digest)
    require(args.sha == os.environ["GITHUB_SHA"], "Workflow SHA mismatch.")
    require(os.environ["GITHUB_REF"] == "refs/heads/main", "Only main can deploy.")
    require(os.environ["GITHUB_REPOSITORY"] == "Project-Gee-MH-Advocacy/GeePrivateBackend",
            "Unexpected repository.")
    files, answer = read_package(args.folder, args.scope if args.stage == "prod" else "both")
    validate(files, args.sha, answer)
    import boto3
    session = boto3.Session(region_name=REGION)
    if args.stage in ("alpha", "gamma"):
        deploy_stage(session, args.stage, files, args.sha, args.digest, args.output)
        return
    require(os.environ.get("GITHUB_EVENT_NAME") == "workflow_dispatch"
            and os.environ.get("GITHUB_RUN_ATTEMPT") == "1"
            and os.environ.get("RELEASE_APPROVAL") == "PUBLISH " + args.sha,
            "Production requires a fresh dispatch confirming the reviewed SHA.")
    expected = plan(session, files, args.sha, answer)
    apply(session, files, args.sha, answer, expected)
    receipt(dict(stage="prod", revision=args.sha, digest=args.digest, scope=args.scope,
                 verified=sorted(files)))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("stage", choices=("fetch", "alpha", "gamma", "prod"))
    parser.add_argument("--run", type=int, required=True)
    parser.add_argument("--sha", required=True)
    parser.add_argument("--folder", required=True, type=Path)
    parser.add_argument("--digest", default="")
    parser.add_argument("--scope", choices=("patient", "founder", "both", "kb"), default="both")
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    if args.stage in ("alpha", "gamma") and not args.output:
        parser.error("The stage output directory is required.")
    try:
        run(args)
    except (Refused, ValueError, RuntimeError) as error:
        print("Stopped.", error, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
