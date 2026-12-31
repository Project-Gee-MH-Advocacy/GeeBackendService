"""Rehearse the two S3 stages in memory on a runner without AWS access."""
import argparse
import hashlib
import os
from pathlib import Path
from unittest.mock import patch

import boto3
from moto import mock_aws

import promote


def rehearse(stage, folder, sha, digest, output):
    if any(os.getenv(key) for key in ("AWS_ACCESS_KEY_ID", "AWS_SECRET_ACCESS_KEY",
                                      "AWS_SESSION_TOKEN", "AWS_WEB_IDENTITY_TOKEN_FILE")):
        raise RuntimeError("Rehearsal requires a runner without AWS credentials.")
    files, answer = promote.read_package(folder, "both")
    promote.validate(files, sha, answer)
    with mock_aws():
        session = boto3.Session(region_name=promote.REGION)
        account = session.client("sts").get_caller_identity()["Account"]
        if account != "123456789012":
            raise RuntimeError("Unexpected simulator account.")
        session.client("s3").create_bucket(
            Bucket=f"project-gee-web-{account}-{stage}",
            CreateBucketConfiguration={"LocationConstraint": promote.REGION},
        )
        # Exercise the publisher with the emulator's account ID in this process only.
        receipt = promote.receipt
        def simulated(data):
            receipt({**data, "mode": "rehearsal", "aws_deployed": False})
        with patch.object(promote, "ACCOUNT_HASH", hashlib.sha256(account.encode()).hexdigest()), \
             patch.object(promote, "receipt", simulated):
            promote.deploy_stage(session, stage, files, sha, digest, output)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("stage", choices=("alpha", "gamma"))
    parser.add_argument("--folder", required=True, type=Path)
    parser.add_argument("--sha", required=True)
    parser.add_argument("--digest", required=True)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    rehearse(**vars(args))
