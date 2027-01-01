# GeeBackendService · Java agent

[GeeBackendService](../README.md) · [Local checks](../README.md#run-checks) · [Technical documentation](https://github.com/Project-Gee-MH-Advocacy/GeeTechnicalDocumentation/blob/main/README.md#java-development-stack)

**Private · Java 21 · Synthetic DEV requests**

The handler uses [GeeRpcFormat](GeeRpcFormat/README.md) to validate messages and tracks outcomes.
[GeeAgentBusinessLogicImpl](https://github.com/Project-Gee-MH-Advocacy/GeeAgentBusinessLogicImpl) selects prompts, drafts and checks evidence.
The input is a fictional library scenario. The [website and SAM simulator](../README.md) have separate entry points.
This handler has no browser route, live model, patient records or network client.

[Build and test](#1-build-and-test) · [Trace a request](#2-trace-a-request) ·
[Change one component](#3-change-one-component) · [Recover](#6-diagnose-and-recover)

```mermaid
flowchart TD
    accTitle: A private DEV invocation
    accDescr: Count every start. Only a supported, current answer can leave the service with text.
    A["IAM invocation"] --> B["Count start"]
    B --> V["Adapt legacy input or read v1"]
    V --> C{"Valid RPC request and scenario?"}
    C -->|Yes| D["Read current passages"]
    D -->|Found| E["Business logic drafts once"]
    P["Pinned prompts"] -.-> E
    P -.-> F
    E --> F["Audit cited passages"]
    F --> G{"Fact Checker accepts and time remains?"}
    G -->|Yes| H["Answer and evidence coverage"]
    C -->|No| J["Outcome only"]
    D -->|Missing or stale| J
    G -->|No| J
    K["Cancellation or failure"] --> J
    H --> L["Count first outcome"]
    J --> L
    L --> R["Validate the response envelope"]
    R -.-> M["Schedule aggregate export"]
```

The service counts a start before it validates the event. A reviewer can reject a draft. An approval still has to pass
the Fact Checker against the original catalogue. All failures withhold the draft. Metrics export runs separately from the reply.

## 1. Build and test

From the **repository root**, use Bash, a JDK 21 with `jar --date`, Git, tar, jq, standard Unix utilities and
`sha256sum` or `shasum`. The first run needs public GitHub access unless local sources are configured.

```bash
bash agent/compatibility/check.sh
bash agent/scripts/test-build.sh
```

The first command compares the current website service with the pinned instructions. The second tests the RPC format and business packages separately, then runs [PipelineTest](src/test/java/com/projectgee/backend/PipelineTest.java)
against the packaged JAR. Expect `Passed 17 DEV requests` and `Identical rebuild and failed-upgrade recovery passed.`
It validates the fictional asset outputs and evidence references. It rebuilds in a path containing spaces,
compares all three artifacts and proves a bad prompt checksum leaves the prior JARs intact.

To check the dependency list without a JDK or network, run `bash agent/scripts/test-lock.sh`.
The [inventory check](scripts/check-lock.sh) runs before any dependency fetch in a full build.
It expects six unique, alphabetically ordered names and complete commit identifiers. A missing module,
a duplicate, an unreviewed name, an extra field, a branch or an incomplete final line must fail.

Use `bash agent/build.sh --rpc-only` for the standalone `agent/build/GeeRpcFormat.jar`. This check runs offline.
Run `bash agent/build.sh --logic-only` to build `agent/build/GeeAgentBusinessLogicImpl.jar`
with the RPC format, orchestrator, Fact Checker and prompt catalogue. [Package tests](https://github.com/Project-Gee-MH-Advocacy/GeeAgentBusinessLogicImpl/blob/main/src/test/java/com/projectgee/businesslogic/BusinessLogicTest.java)
run without backend classes. Use `bash agent/build.sh` to also build `agent/build/agent.jar` with the handler,
telemetry and the tested business package. Only the combined JAR is a Lambda artifact.
Delete the three JARs to clean up. Temporary sources and classes are removed on exit.

**Offline builds.** Put one Git clone per entry in [sources.lock](sources.lock) under a common directory.
Each clone must contain the pinned commit. Set `GEE_SOURCES` to that directory's absolute path before running
the commands above. The [resolver](scripts/resolve.sh) reads the committed objects, ignoring working tree edits.
No AWS account, model key, Maven repository or external Java runtime library is required.

## 2. Trace a request

The entry point is `com.projectgee.backend.DevHandler::handleRequest`. New callers send
`{"version":1,"scenario":"map"}` and receive the same version in the response. Unknown versions
return only the supported version and `unavailable`. The original caller still sends exactly one field.

```json
{"scenario":"map"}
```

The fixture selects intent 7, topic 0 and style `next` in edition `library-v1`. The only passage is `guide:1`.
The draft quotes it and cites `guide`. The audit identifies the first claim and flags the question as neutral.
The Fact Checker verifies the original text and edition before the handler returns this object.

```json
{
  "outcome": "ready",
  "answer": "Printed maps are available at the welcome desk.",
  "ask": "Could you explain where to find a map?",
  "citations": ["guide"],
  "coveragePercent": 100
}
```

**The control case** changes just the scenario to `unsupported`. The reviewer deliberately approves a claim about
postal delivery. The source says nothing about delivery. The Fact Checker rejects the claim and the whole response becomes
`{"outcome":"unavailable"}`. Even the original passage stays private.

| Input                                     | Result                     | Reason                                                   |
| ----------------------------------------- | -------------------------- | -------------------------------------------------------- |
| `map`                                     | `ready`                    | Every factual claim has current evidence.                |
| `unsupported`, `unsafe`                   | `unavailable`              | The Fact Checker rejects the claim or the audit vetoes the answer. |
| `missing`, `stale`                        | `unavailable`              | The catalogue has no current passage.                    |
| `cancel`                                  | `cancelled`                | The caller cancels before work begins.                   |
| `timeout`, `interrupted`                  | `timed_out`, `interrupted` | The fixture simulates a failed lookup.                   |
| Unknown, missing, extra or mistyped field | `unavailable`              | Input rejected before generation.                        |

Only `ready` includes text. Coverage is the share of factual claims supported by the checked evidence.
It must reach 100% to release a draft. It says nothing about the probability that an answer is correct.

## 3. Change one component

| Responsibility    | Start here                                                                 | Preserve                                                       |
| ----------------- | -------------------------------------------------------------------------- | -------------------------------------------------------------- |
| Lambda entry      | [DevHandler](src/main/java/com/projectgee/backend/DevHandler.java)         | Count before parsing and finish once.                          |
| RPC contracts     | [GeeRpcFormat](GeeRpcFormat/README.md) | Versioned schemas, field checks and cross-field consistency. |
| Input and output  | [DevProtocol](src/main/java/com/projectgee/backend/DevProtocol.java)       | Exact allowlist and outcome-only failures.                     |
| Request lifecycle | [AgentService](src/main/java/com/projectgee/backend/AgentService.java)     | Shared workers and one request deadline.                       |
| Fictional data    | [LibraryFixture](src/main/java/com/projectgee/backend/LibraryFixture.java) | Keep all synthetic behaviour outside the coordinator.          |
| Decision pipeline | [GeeAgentBusinessLogicImpl](https://github.com/Project-Gee-MH-Advocacy/GeeAgentBusinessLogicImpl/blob/main/src/main/java/com/projectgee/businesslogic/GeeAgentBusinessLogicImpl.java) | Bind the catalogue and separate model callbacks for each request. |
| Instructions      | [PromptLibrary](https://github.com/Project-Gee-MH-Advocacy/GeeAgentBusinessLogicImpl/blob/main/src/main/java/com/projectgee/businesslogic/PromptLibrary.java)   | Resolve only trusted topic labels. Reject missing resources.   |
| Model contracts   | [AnswerModel](https://github.com/Project-Gee-MH-Advocacy/GeeAgentBusinessLogicImpl/blob/main/src/main/java/com/projectgee/businesslogic/AnswerModel.java)       | Separate drafter and reviewer interfaces with remaining time.  |
| Generation        | [DraftGenerator](https://github.com/Project-Gee-MH-Advocacy/GeeAgentBusinessLogicImpl/blob/main/src/main/java/com/projectgee/businesslogic/DraftGenerator.java) | A single topic requires exactly one citation.                  |
| Verification      | [VerifiedAnswer](https://github.com/Project-Gee-MH-Advocacy/GeeAgentBusinessLogicImpl/blob/main/src/main/java/com/projectgee/businesslogic/VerifiedAnswer.java) | Review cited originals and check the full edition with the Fact Checker. |
| Aggregate export  | [ServiceTotals](src/main/java/com/projectgee/backend/ServiceTotals.java)   | Bounded queue and no request content.                          |

For a business rule change, run `bash scripts/test.sh` in GeeAgentBusinessLogicImpl first.
After review, pin the merged commit in [sources.lock](sources.lock) and rerun the checks in section 1.
The build takes both Java source trees from that commit. It never runs the library's build scripts.

The backend implements the typed model interfaces. Prompt and evidence adapters stay internal to the business package. A replacement reviewer needs only the review interface.
The service passes no draft capability to the checker. To exercise a new failure, change the fictional fixture
and add an expectation in the public [agent contract](https://github.com/Project-Gee-MH-Advocacy/GeeTestingPlatform/tree/main/agent)
before updating the corresponding pin. Keep private wiring tests here.

**Time and capacity.** [GeeAgentOrchestrator](https://github.com/Project-Gee-MH-Advocacy/GeeAgentOrchestrator) shares three seconds across the queue, lookup,
generation and verification. Two workers accept two more queued tasks. Only a transient local read can retry
once after 5–15 ms of jitter, if time remains. Never retry generation or review. On a worker exception the
caller rechecks interruption, cancellation and expiry before classifying an ordinary adapter failure.
[GeeAgentFactChecker](https://github.com/Project-Gee-MH-Advocacy/GeeAgentFactChecker) independently checks the evidence. The AWS function timeout is a separate outer limit.

## 4. Update prompts safely

1. Review the change in [GeeLargeLanguageModelPrompts](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts). Pin the reviewed commit in [sources.lock](sources.lock).
2. Inspect the Markdown outputs of [the renderer](scripts/prompts.sh). Review single and multiple citations,
   the ordinary audit and the form-specific audit. Compare their digests with [prompts.sha256](prompts.sha256).
   Change a digest only after reviewing the rendered wording and affected evaluations.
3. Run both commands in section 1. The JAR contains eleven Markdown resources, including the question template,
   separator, nine ordered intents in one file and four styles. It excludes preview prompts and test code.
4. Review the [compatibility check](compatibility/check.sh) separately. The older service uses preview generation
   wording and a stricter relevance rule. The [comparison](compatibility/project.jq) checks that difference,
   citation modes, the form rule, questions and 13 shared focus entries. A [private digest](compatibility/private.sha256)
   covers 19 additional entries, channel instructions, the procedure tone and the drafting and review
   instructions for grounded answers and follow-ups. The checker scopes each pair to its own function.
   The check runs the pinned catalogue importer and reads gateway files as data. It also compares all
   twelve DEV fixture files against the shared Markdown sources.

Edit the [gateway prompts](../outputs/AWS/gee-com/ai/prompts/) in Markdown. Review the shared catalogue
and private wording together before changing the compatibility digest. The site build verifies the
resolved catalogue and the packaged gateway tests exercise the resulting requests.

## 5. Account for incomplete work

[GeeAgentTelemetry](https://github.com/Project-Gee-MH-Advocacy/GeeAgentTelemetry) records starts separately from the first observed outcome.
The 17 public requests produce 17 starts, 2 ready, 12 unavailable, 1 cancelled, 1 timed out and 1 interrupted.
An unmatched start can indicate work in progress or a missing observation. Never infer a successful response from it.

The exporter writes two JSON records to standard output per nonempty batch.
The first preserves the six service counts in the v1 RPC totals format.
The second has `metricSet` set to `GeeAgentDevServiceV1` and up to 54 fixed numeric
[service metrics](https://github.com/Project-Gee-MH-Advocacy/GeeAgentTelemetry/blob/8cd3c3532ba5cc8d19fb8a931445e8e19a489a81/README.md#51-read-service-metrics).
These are synthetic DEV measurements. Keep them separate from live traffic and public statistics.
The worker creates no CloudWatch custom metrics and makes no network calls.

Filter the second record by `metricSet` to investigate slow requests or lost exports.
Sum the seven duration bands to count observed endings. Sum `DURATION_5000_TO_10000_MS`
and `DURATION_GT_10000_MS` for endings over five seconds. Skip the ratio when no endings
were observed. Use the maximum of `PEAK_UNRESOLVED` for peak open starts per worker.
Check `SCHEDULE_REJECTED` for queue pressure and `DROPPED_OBSERVATIONS` for uncertain sends.
Send results appear in the next nonempty batch, so the last result may stay local.

The [24 pipeline fields](https://github.com/Project-Gee-MH-Advocacy/GeeAgentTelemetry/blob/8cd3c3532ba5cc8d19fb8a931445e8e19a489a81/README.md#52-find-a-slow-or-failing-step)
arrive with the first observed ending. Compare `WORKER_QUEUE_US` with `WORKER_STARTS` to find
mean wait time. Divide lookup, draft and check duration totals by their respective sample
counts. A refused worker has no lookup. A stale catalogue stops before a model call.
An unsupported claim counts as a rejected check, while an exception counts as an error.
Only a second catalogue read counts as a retry.

The local draft and review adapters count each simulated call and report zero cost.
A provider adapter must supply its known charge in millionths of a US dollar or report
an unknown amount. Missing cost must stay unknown. Never accept charges from request fields.
To roll back, restore the previous adapter and both library pins together. Rebuild and
verify the same v1 totals, with no new fields on the response.

A single worker can have one more flush queued.
The private tests hold that queue, refuse scheduling and fail delivery. None of those conditions retries an answer.
A failed send drops its detached batch. Runtime suspension or termination can lose a final flush.
Keep client counts separate. Never log prompts, topics, source IDs, user text or exception payloads.

## 6. Diagnose and recover

| Symptom                         | First check                                            | Recovery                                                                           |
| ------------------------------- | ------------------------------------------------------ | ---------------------------------------------------------------------------------- |
| Pin or checksum failure         | Inspect the changed lock entry and prompt output.      | Restore the last reviewed pin and digest together. Rebuild twice.                  |
| A map request returns no answer | Run the contract and check the edition and passage ID. | Restore the fixture or adapter. Verify both `map` and `unsupported`.               |
| Totals lag                      | Check exporter saturation and process shutdown.        | Compare aggregate starts and endings over a wider interval. Never replay requests. |
| Template or JAR mismatch        | Compare the JAR digest with the workflow summary.      | Stop. Retrieve the matching build or rebuild the reviewed revision.                |

The [Java workflow](../.github/workflows/agent.yml) is paused. When enabled, it synthesizes the private
DEV stack with a placeholder account. It retains the JAR for seven days after a successful private main push.
The artifact archive and deployed **JAR** have different digests. Use the JAR digest for verification.

| Check | Inputs | What it proves |
| --- | --- | --- |
| Local Java contract | 17 original requests and 24 versioned cases | The adapter implements both contracts and recovers after failures. |
| CDK synthesis | Tested JAR and template | The stack can be packaged without invoking a function. |
| [CDK operator checks](https://github.com/Project-Gee-MH-Advocacy/GeeAwsInfrastructureCDK/blob/b2bfc4af54ef8cf46a182b6965a9c57f630a4e05/scripts/dev.sh) | Eight named scenarios and one malformed request | Only `map` can return text across these nine invocations. |

A live check requires the approved DEV identity, `java21` runtime and matching digest.
The build and workflow have no deployment step.

Report reproducible failures privately to the maintainers with only the revision, failing check and synthetic
scenario. Recheck this guide when the event format, pins, retention, time budget or release process changes.
