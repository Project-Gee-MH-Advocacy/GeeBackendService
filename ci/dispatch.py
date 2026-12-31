"""Check the private main release or request its promotion through GitHub Actions."""
import argparse
import json
import os
import re
import subprocess
import sys

from fetch_release import REPOSITORY, WORKFLOW, Refused, check_run, metadata, positive, require, select_artifact


URL = f"https://github.com/{REPOSITORY}/actions/workflows/verify-package.yml"
SCOPES = ("patient", "founder", "both", "kb")


def _tip():
    result = subprocess.run(
        ["gh", "api", "--hostname", "github.com", "--method", "GET",
         f"repos/{REPOSITORY}/git/ref/heads/main"],
        stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
        env={**os.environ, "GH_PROMPT_DISABLED": "1", "GH_NO_UPDATE_NOTIFIER": "1"},
        timeout=30, check=True,
    )
    ref = json.loads(result.stdout)
    sha = ref["object"]["sha"]
    require(ref["ref"] == "refs/heads/main" and ref["object"]["type"] == "commit"
            and re.fullmatch("[0-9a-f]{40}", sha), "Invalid main revision.")
    return sha


def _candidate(sha):
    workflow = WORKFLOW.rsplit("/", 1)[-1]
    runs = metadata(f"workflows/{workflow}/runs?branch=main&event=push&head_sha={sha}&per_page=1")
    require(runs["total_count"] == 1 and len(runs["workflow_runs"]) == 1,
            "Expected one GitHub Actions push run for the current main revision.")
    run_id = runs["workflow_runs"][0]["id"]
    require(positive(run_id), "Invalid GitHub Actions run ID.")
    repo_id, attempt = check_run(sha, run_id)
    require(repo_id == 1519397221, "Unexpected private repository ID.")
    artifact = select_artifact(sha, run_id, repo_id, attempt, None)
    return run_id, attempt, artifact["id"], artifact["digest"]


def main(argv=None, *, scope=None):
    parser = argparse.ArgumentParser(
        description=__doc__, allow_abbrev=False,
        epilog="Use --publish --sha only after approving the exact release and the media it contains. " + URL)
    if scope is None:
        parser.add_argument("--scope", choices=SCOPES, required=True)
    elif scope not in SCOPES:
        parser.error("Unknown site scope.")
    actions = parser.add_mutually_exclusive_group()
    actions.add_argument("--check", action="store_true", help="Read GitHub run and artifact metadata (default).")
    actions.add_argument("--offline", action="store_true", help="Check this launcher without connecting.")
    actions.add_argument("--stage", action="store_true", help="Request staging only, without production approval.")
    actions.add_argument("--publish", action="store_true", help="Approve this exact release and its media.")
    parser.add_argument("--sha", help="Full 40-character private GitHub main SHA, mandatory for publishing.")
    raw = sys.argv[1:] if argv is None else argv
    args = parser.parse_args(raw)
    scope = scope or args.scope
    for flag in ("--scope", "--sha", "--publish", "--check", "--offline", "--stage"):
        if sum(a.split("=", 1)[0] == flag for a in raw) > 1:
            parser.error("Each argument may be supplied only once.")
    if args.sha is not None and not re.fullmatch("[0-9a-f]{40}", args.sha):
        parser.error("--sha needs the full lowercase GitHub commit SHA.")
    if args.publish and not args.sha:
        parser.error("Review the release and media first, then supply --publish --sha SHA.")
    if args.offline:
        print(f"Launcher syntax OK for {scope}. No network calls made.")
        return 0

    print(URL)
    sending = False
    try:
        sha = _tip()
        require(args.sha is None or args.sha == sha, "The requested SHA differs from current main.")
        candidate = _candidate(sha)
        run_id, attempt, artifact_id, digest = candidate
        print(f"{scope} · main {sha}")
        print(f"Successful push run {run_id}, attempt {attempt}, artifact {artifact_id}, {digest}")
        if not args.stage and not args.publish:
            print("Read-only check complete. Review the package and media before requesting publication.")
            return 0
        require(_candidate(sha) == candidate and _tip() == sha,
                "The run, artifact or branch changed. Review the new release first.")
        approval = f"PUBLISH {sha}" if args.publish else ""
        sending = True
        subprocess.run(
            ["gh", "workflow", "run", "verify-package.yml", "--repo", REPOSITORY, "--ref", "main",
             "-f", f"run_id={run_id}", "-f", f"scope={scope}", "-f", f"approval={approval}"],
            stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
            env={**os.environ, "GH_HOST": "github.com", "GH_PROMPT_DISABLED": "1",
                 "GH_NO_UPDATE_NOTIFIER": "1"}, timeout=45, check=True,
        )
        print("Publication requested." if args.publish else "Staging requested without production approval.")
        print("Check the workflow for the final result.")
        return 0
    except FileNotFoundError:
        print("GitHub CLI (gh) was not found. Open the workflow link above in your browser.", file=sys.stderr)
    except Refused as exc:
        print(str(exc), file=sys.stderr)
    except (OSError, subprocess.SubprocessError, KeyError, ValueError, TypeError, IndexError):
        if sending:
            print("Dispatch unconfirmed. Check GitHub Actions before retrying.", file=sys.stderr)
        else:
            print("Unable to verify the release. Check gh authentication, access and run status.", file=sys.stderr)
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
