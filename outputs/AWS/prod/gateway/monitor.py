"""Check the public package with fixed questions. Only the production job emits metrics."""
from pathlib import Path
import json, os, subprocess, sys
here = Path(__file__).resolve().parent
sys.path.insert(0, str(here.parents[1]/"dev"))
import gateway

def measure(directory):
    result = subprocess.run(["node", str(here/"monitor.cjs"), directory],
                            capture_output=True, check=True, timeout=150)
    rows = json.loads(result.stdout)
    gateway.require(type(rows) is list and len(rows)==28)
    report = gateway.summarize(rows)
    expected = [4,4,3,4,4,3,3,3,3,3,2,2,4,4]*2
    # Score drift is a monitoring fault. An independently wrong answer stays visible.
    if not report["WrongAnswer"]:
        gateway.require([r["checks"] for r in rows]==expected and report["UngradedAnswer"]==2)
    return report

if __name__ == "__main__":
    prod = os.getenv("CODEBUILD_BUILD_ARN","").startswith(
        "arn:aws:codebuild:ca-central-1:436001847949:build/project-gee-prod-gateway:")
    if prod:
        gateway.NAMESPACE="ProjectGee/PROD"
        gateway.DIMENSIONS={"Service":"GeeGateway","Suite":"PublicPreview"}
    try:
        totals=measure(sys.argv[1])
        code=int(totals["WrongAnswer"]>0)
    except (ValueError, TypeError, IndexError, KeyError, OSError, subprocess.SubprocessError):
        totals,code={"GatewayFailure":1},2
    print(json.dumps(gateway.event(totals) if prod else totals,separators=(",",":"),allow_nan=False))
    sys.exit(code)
