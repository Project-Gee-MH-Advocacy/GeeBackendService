# Answer and fact-check routes

The browser continues to send a catalogue selection to `POST /gee-answer`.
The [gateway](answer.py) chooses the operation and supplies the evidence.
A status request invokes neither model handler.

| Private Lambda | Entry point | Accepted operation |
| --- | --- | --- |
| `gee-find-answer` | [FindAnswerHandler](workers/FindAnswerHandler.java) | Draft a general, guided or follow-up answer with `answer_rights`. The IAM-only synthetic probe uses `submit_body`. |
| `gee-fact-check` | [FactCheckHandler](workers/FactCheckHandler.java) | Review a supplied draft against its evidence with `check_answer`. |

The gateway calls each handler directly. Fact Check can review a supplied draft
without calling Find Answer. The [stack](stack.py) gives each handler its own
execution role and restricts model access to the approved profiles. Neither
worker can invoke the other or access the counter table. Only the gateway
has an HTTP integration.

The gateway checks the route and revision before reading a result. It withholds
unverified answers on timeout, incomplete review, unsupported claims or a
mismatched reply. It never retries a review through the drafting function.

## Verify locally

From the repository root, use JDK 21 and the gateway test environment with
Python 3 and boto3. Set `TEST_PYTHON` to select the interpreter if needed.

```bash
bash outputs/AWS/gee-com/ai/workers/build.sh --gateway
```

This runs the transport tests, simulates Bedrock and replays the gateway
fixtures through both packaged entry points. Each request must succeed on
its assigned handler and fail on the other before any model call.
Omit `--gateway` for Java-only tests. Neither mode contacts AWS.

## Package for a release

```bash
bash outputs/AWS/gee-com/ai/workers/build.sh --gateway /tmp/gee-workers.jar
```

Choose a new output path. Stage the tested JAR as a versioned object in
`ca-central-1`. Supply `WorkerBucket`, `WorkerKey` and `WorkerVersion` (the S3
object version ID) alongside the existing `Gateway` and `KeyArn` parameters.
Check that the two fixed function names are available on first deployment.
Both private handlers use the same versioned JAR and check its embedded
source digest at startup. Build the site, gateway template and workers from the
same checkout. Verify the new revision with the scheduled probe before serving
the updated site. A website-only release cannot install these functions.
