# GeeBackendService

[ProjectGee.com](https://projectgee.com/) · [How Gee works](https://projectgee.com/rights/how-it-works) · [Technical documentation](https://github.com/Project-Gee-MH-Advocacy/GeeTechnicalDocumentation#readme) · [Service contract](https://github.com/Project-Gee-MH-Advocacy/GeeTechnicalDocumentation/blob/main/documentation/architecture/service-contract.md)

**Public repository** · This repository contains the [website and answer service](outputs/), a
local simulator, an AWS SAM development template and a separate [Java 21 DEV agent](agent/README.md).
Access to the deployed workers, AWS resources and private dependencies requires separate permissions.
Use the [public test suite](https://github.com/Project-Gee-MH-Advocacy/GeeTestingPlatform) for contributions with fictional data.

**Use GeeBackendService for all new backend changes, pull requests and releases.** [Move an existing checkout](#move-an-existing-checkout) or [start a fresh preview](#start-a-contributor-preview). The public predecessor, `GeePrivateBackend`, is retired. See the [migration records](#migration-records).

**Table of contents**

- **Task** — Get started
  - **Read in order** — [Java answer service](#java-answer-service) · [Local development](#local-development) · [Move a checkout](#move-an-existing-checkout) · [Contributor preview](#start-a-contributor-preview)
- **Task** — Follow a question
  - **Read in order** — [Trace a review hearing request](#trace-a-review-hearing-request) · [Both websites and test records](#run-both-websites-and-test-records) · [Select the answer service](#select-the-answer-service)
- **Task** — Test a change
  - **Read in order** — [Optional AWS sandbox](#optional-personal-aws-sandbox) · [Run checks](#run-checks) · [Java agent checks](#java-agent-checks)
- **Task** — Verify a release
  - **Read in order** — [Production health checks](#five-minute-production-health-checks) · [Release verification](#release-verification) · [Website promotion](#website-promotion)

> **Local verification** · Run `./gee check` and `./gee local --smoke`. With Docker and the AWS SAM CLI, also run `./gee sam --smoke`.
>
> [DEV web](#github-actions-for-dev-web) and [DEV workers](#github-actions-for-dev-workers) require `github.event.repository.private == true`.
> While this repository is public, GitHub skips both builds and their deployments on pushes and manual runs.
> For the patient website use [manual website release](#website-promotion). The legacy jobs stay paused.
> Record the revision, commands and local results with every change.

## Java answer service

The website candidate uses [Java 21](outputs/AWS/gee-com/ai/LambdaHandler.java) for the answer Lambda.
It validates public topic codes, selects sources, asks Bedrock to draft and audit, and checks the evidence.
The [DEV agent](agent/README.md) has its own handler and simulated model. Deployment of the website candidate is unverified.

### A request through the website candidate

```mermaid
sequenceDiagram
    accTitle: How an answer reaches the browser
    accDescr: The Java gateway calls two independent private workers. It checks both replies against the active catalogue and withholds the answer when review fails.
    participant B as Browser
    participant G as Java gateway
    participant D as gee-find-answer
    participant F as gee-fact-check
    participant M as Bedrock
    B->>G: POST /gee-answer with topic codes
    G->>G: Validate selection and retrieve evidence
    G->>D: Request a draft with selected passages
    D->>M: Generate
    M-->>D: Draft and citations
    D-->>G: Return draft
    G->>F: Submit draft and evidence for review
    F->>M: Check claims
    M-->>F: Review
    F-->>G: Return findings
    alt Supported claims and matching revision
        G-->>B: Answer with proof
        B->>B: Check active selection and citations
    else Timeout or failed review
        G-->>B: Withhold the draft
        B->>B: Keep the prepared guidance
    end
```

In a two-slot deployment the [Java router](outputs/AWS/gee-com/ai/Router.java) checks the origin and
forwards each request once to the gateway that matches the browser’s catalogue revision. It drops
client addresses and unrelated headers. Everyday chat also requires consent and a chat-enabled revision.
The gateway selects both [private routes](outputs/AWS/gee-com/ai/README.md)
and checks the revision on each reply. A status request skips both workers. If the draft fails, the
gateway stops before review. The two workers have separate permissions and share one versioned JAR.

### Build and test offline

Run from the repository root with Bash, JDK 21 and Node.js 24. Choose new output paths. The tests use fictional requests
and simulated AWS responses. The builders work offline and never upload the resulting files.

```bash
bash outputs/AWS/gee-com/build.sh test
node --test ci/dev-workers/test.cjs
bash outputs/AWS/gee-com/build.sh answer ../gee-answer
bash outputs/AWS/gee-com/build.sh sites ../gee-sites
node outputs/AWS/gee-com/fact-checker-test.cjs ../gee-sites/gee-com.html
bash ci/check-release.sh
```

For a website-only change, [build against the existing gateway](outputs/AWS/gee-com/deploy/README.md#build-a-page-for-the-existing-gateway) with `patient FILE --match-page SNAPSHOT`. This option requires an identical public catalogue. The default builds still pair the page with the gateway from the same checkout.

For a release that includes the [V22 local rights guide](outputs/AWS/gee-com/rights21/README.md), run the Java 21 assembler on the base page before calculating the final digest. Keep the classic page for deep links and fallback. The ordinary site build leaves the base unchanged.

- **Output** — `gee-answer.jar` and `gee-answer.json`
  - **Check before release** — Verify `SHA256SUMS`. The same versioned JAR contains `LambdaHandler::handleRequest` for answers and `Router::handleRequest` for routing. Use the [Java 21 deployment planner](outputs/AWS/gee-com/deploy/README.md) for two-slot changes. The stack uses the existing `Gateway` and `KeyArn`, plus `CodeBucket`, `CodeKey` and `CodeVersion`.
- **Output** — `gee-workers.jar`
  - **Check before release** — Both private [Bedrock handlers](outputs/AWS/gee-com/ai/README.md) share this artifact. Set `WorkerBucket`, `WorkerKey` and `WorkerVersion` to its versioned object. Check the worker digest and gateway revision together.
- **Output** — `gee-com.html` and `public.zip`
  - **Check before release** — Match the page catalogue to `version.txt` and the deployed answer revision. Retain the previous page, template and exact JAR versions together for rollback.

If the inline router still serves two revisions, use the [router-only migration](outputs/AWS/gee-com/deploy/README.md#keep-both-revisions-during-router-migration) to plan a Java 21 upgrade while preserving both answer versions, chat settings and the served page. The planner runs offline. Applying its plans requires separate routing review.

Keep the two answer JARs separate from the ten-file release archive. The archive includes `runtime.jar` for the page, counter, dashboard and identity handlers. Website promotion cannot install a runtime. Before a separately approved infrastructure change, stage the exact JAR in a versioned, private S3 bucket in the stack region. Supply `RuntimeBucket`, `RuntimeKey` and `RuntimeVersion` to the patient, regional and identity templates. The page switch has its own artifact and parameters `SwitchBucket`, `SwitchKey` and `SwitchVersion`. Keep the previous templates and object versions together for rollback.

`build.sh test` exercises the packaged router and the offline planner, including inline router migration,
both slot directions, rollback, chat consent, request filtering and failure without replay.
The DEV worker preflight rejects any runtime or handler other than `java21` and `Pipeline::handleRequest`.

The [Java 21 service checks](outputs/tests/services.sh) use synthetic records and local AWS doubles. Run these commands from a clean checkout. The package commands require new output paths.

```bash
bash outputs/tests/services.sh all
bash outputs/tests/services.sh public_routes
bash outputs/tests/services.sh package ../runtime.jar
bash ci/release.sh package-switch ../switch.jar
```

The [offline release checks](ci/check-release.sh) compare the contributor revisions, check workflow file paths
and run the Java launcher, preview, monitor and gateway tests. Expect `Release checks passed` followed by
the test revision. If a pin differs, review the new test commit and update the reusable jobs, checkout and
local setup together. If a file is missing, check the build entry point and preview checkout before retrying.
The checks use temporary directories and leave the two requested build directories for inspection.

## Local development

Run the web client against a predictable test service. Use the same commands on a Mac or Linux.
The default run needs Node.js 24 and Bash. It starts on loopback, costs nothing and requires no AWS login.
Use fictional examples only.

### Move an existing checkout

Check which repository your remote points to and confirm that you can read the new backend before changing anything.

```bash
git status --short --branch
git remote get-url origin
git remote get-url --push --all origin
git ls-remote --exit-code https://github.com/Project-Gee-MH-Advocacy/GeeBackendService.git refs/heads/main
```

Continue only if the lookup returns a commit and both remote URLs point to `Project-Gee-MH-Advocacy/GeePrivateBackend`. If `origin` is a fork or has a separate push URL, use a [fresh checkout](#start-a-contributor-preview) to avoid pushing to the wrong repository.

```bash
git remote set-url origin https://github.com/Project-Gee-MH-Advocacy/GeeBackendService.git
git remote get-url --push --all origin
git fetch --no-prune origin
git log --oneline --left-right HEAD...origin/main
```

For SSH, use `git@github.com:Project-Gee-MH-Advocacy/GeeBackendService.git` in both commands that take a URL. Verify that the only push destination is **GeeBackendService** before sharing changes. The commands leave your working files alone and keep old remote-tracking branches for comparison. In the log, `<` marks local commits and `>` marks commits from the new main branch. Compare the files before merging because some changes were copied as separate commits.

## Start a contributor preview

Clone the public repository. The bundled [web fixtures](dev/snapshot/web/)
match [GeeTestingPlatform at 033fbad5](https://github.com/Project-Gee-MH-Advocacy/GeeTestingPlatform/tree/033fbad5d9b549ff981143fe8c95f69d706fddfc/web).
An adjacent GeeTestingPlatform checkout takes precedence when available. To test only the pinned snapshot,
run `node dev/snapshot/web/run.cjs` from this repository’s root. The README inside the snapshot uses
paths relative to the original public checkout. Keep its files identical to the recorded revision.

```bash
git clone https://github.com/Project-Gee-MH-Advocacy/GeeBackendService.git
cd GeeBackendService
./gee check
./gee local
```

Open [the preview](http://127.0.0.1:4173/) once the URL appears in the terminal. Try **How do I ask for a review hearing in BC?**
and expand **Review simulated request**. The first request checks availability. Clicking **Send to simulator** returns
the [fixed A25 example](#trace-a-review-hearing-request) from the contributor consent tests. Try another topic to see the unavailable-answer flow.
Clear the chat and check [source search](http://127.0.0.1:4173/rights/data-sources) with “Form 7 and section 25”.

A developer changing a fixture can restart with Control-C and the same command. To use your own clone, set
`GEE_TESTING_PLATFORM` to its path. For the optional full testing checkout, run the following from the directory containing
this project. The revision is the public version used in the development workflow.

```bash
git clone https://github.com/Project-Gee-MH-Advocacy/GeeTestingPlatform.git
git -C GeeTestingPlatform switch --detach ded99b721e5ae5454efcc6d34b0dbd4743d4619a
cd GeeBackendService
./gee local --smoke
```

## Trace a review hearing request

In the contributor preview, filter the Network panel by `/gee-answer` and reload the page. The first POST
checks availability. Ask **How do I ask for a review hearing in BC?** and open **Review simulated request**.
The prepared Form 7 guidance is already visible. Leave the defaults in place and click **Send to simulator**
to see the second POST.

```mermaid
sequenceDiagram
    accTitle: A review hearing in the contributor preview
    accDescr: The browser checks availability and answers locally. A confirmed selection becomes one named scenario. The transport checks the simulator reply before the browser checks its evidence.
    participant B as Browser
    participant G as Local gateway
    participant T as Transport
    participant S as Simulator
    B->>G: POST /gee-answer · status
    G->>T: ready
    T->>S: Run ready fixture
    S-->>T: ready
    T-->>G: ready
    G-->>B: 200 · ready
    B->>B: Route locally and show Form 7
    opt Send to simulator
        B->>G: POST /gee-answer · ask/7/18/next/0
        G->>G: Validate origin, headers, codes and limits
        G->>T: review
        T->>S: Run review fixture
        S-->>T: Fixed answer and A25 evidence
        alt Local result or matching remote result
            T-->>G: answered
            G-->>B: 200 · answer, citation and proof
            B->>B: Check evidence and active request
        else Invocation failure or mismatch
            T-->>G: Error
            G-->>B: 503 · offline
            B->>B: Keep prepared guidance
        end
    end
```

The [gateway](dev/gateway.mjs) receives `text/plain`. In this example, `7` selects the request intent,
`18` selects review hearings, `next` asks for an answer and next step, and `0` leaves the tally off.
[`scenarioFor`](dev/transport.mjs) reduces that selection to `{"scenario":"review"}` before any Lambda
invocation. Every valid question with topic `18` alone gets this fixture. All other valid topic lists select `withhold`.

[The handler](dev/simulator/index.js) always runs in process to produce the expected result. In SAM and
personal AWS modes, the transport also invokes Lambda and compares the entire response to that result.
The [target design](https://github.com/Project-Gee-MH-Advocacy/GeeTechnicalDocumentation#2-sample-request-flow)
describes retrieval, generation and fact checking. The simulator uses fixed data for all three modes.

<details>
<summary>Test rejection, fallback and late replies</summary>

- **Input or event** — Duplicate topic in `ask/7/18.18/next/0`
  - **Expected result** — HTTP 400 before invocation
  - **Regression test** — [Gateway](dev/tests/gateway.test.mjs)
- **Input or event** — Valid selection with another topic list
  - **Expected result** — HTTP 200 with `withheld`. The local answer stays available.
  - **Regression test** — [Smoke check](dev/smoke.mjs)
- **Input or event** — Lambda returns a different fixture
  - **Expected result** — HTTP 503 with `offline`
  - **Regression test** — [Transport](dev/tests/transport.test.mjs)
- **Input or event** — Mocked reply repeats a citation
  - **Expected result** — The browser rejects the reply and keeps the prepared answer.
  - **Regression test** — [Consent](dev/snapshot/web/consent.cjs)
- **Input or event** — Clear the chat before a delayed reply
  - **Expected result** — The reply cannot restore the cleared exchange.
  - **Regression test** — [Consent](dev/snapshot/web/consent.cjs)

Run `./gee check` for offline coverage. Use `./gee local --smoke` to exercise HTTP on loopback.

</details>

## Run both websites and test records

Maintainers can run the public builders and records application from the tracked source in this repository.
Set `GEE_SOURCE` to the directory containing `server.mjs`, `AWS/` and `tests/`. Use a trusted checkout. On macOS the [launcher](Start-Project-Gee-Dev.command) also detects an outputs directory at this repository’s root. Run it with GEE_SOURCE set when the source lives elsewhere.
The builders require JDK 21, Bash and unzip. They are called as separate commands. The development launcher
never launches the original database or changes its files.

```bash
export GEE_SOURCE="$PWD/outputs"
./gee check
./gee local
```

- **Local address** — [Patient site](http://127.0.0.1:4173/)
  - **What to try** — Direct navigation, search, story and Chat with Gee
- **Local address** — [Founder site](http://127.0.0.1:4174/landing)
  - **What to try** — Entry choices, fictional guest waiver, guide and sign-out
- **Local address** — [Records](http://127.0.0.1:4175/admin)
  - **What to try** — Use the temporary admin login printed in the terminal. Try a file from the checkout’s tests/fictional directory.

The records process uses a new in-memory SQLite database, a separate cookie and a temporary copy of allowed files.
It excludes private databases, cloud connectors, report readers, receipt files and queued work. Every restart clears
the records, invitations and sessions. A guest session on the founder site expires after 15 minutes. Local browser
preferences can survive a restart. External articles, email and phone links in the two original websites are real.
The contributor preview uses example destinations.

The two public pages are assembled from the checkout at startup. Local changes include a development notice,
disabled live analytics, separate controls for the reflection and story, and a simulator for optional replies.
The synthetic browser API and development Lambda are test tools. The live private service, Bedrock, production
identity providers, email delivery, visitor totals, speech services and real uploads remain disconnected.

## Select the answer service

- **Command** — `./gee local`
  - **Runtime** — In-process handler
  - **Requirements** — Node 24 and Bash
- **Command** — `./gee sam`
  - **Runtime** — Same handler in a local Lambda container
  - **Requirements** — AWS SAM CLI and a running local Docker engine
- **Command** — `./gee aws`
  - **Runtime** — Same handler in your own AWS account
  - **Requirements** — AWS CLI v2, personal profile and a deployed sandbox

The site and records listeners stay on 127.0.0.1 in every mode. The gateway rejects unknown request shapes and
converts selections into three fixed scenarios, `ready`, `review` or `withhold`. Only the scenario goes to Lambda.
The gateway checks the reply against the local fixture before serving it. A mismatch shows the fallback.
The gateway limits requests to four at once and 60 per minute per site. These local limits do not cap account charges.

To test a running mode and exit, add `--smoke`. Startup checks the pages, rejection of raw text, answered
and withheld cases, and the guest cycle where available. The SAM command starts and stops
[sam local start-lambda](https://docs.aws.amazon.com/serverless-application-model/latest/developerguide/using-sam-cli-local-start-lambda.html)
on port 3011. Its first run may download the Node 24 Lambda image. It clears inherited AWS credentials and ignores
the default AWS configuration. Use `GEE_PORT=5173 ./gee local` to move the three web ports together.

### Synthetic DEV templates

Use the checked-in `Delivery.json` and `FictionalDev.json` in `outputs/AWS/dev` as the source of truth.
The local builder checks that the old delivery triggers stay disabled. An initial stack omits the four
processing workers. To include them, pass the `build/<sha256>.zip` key printed by the bundle command.

```bash
bash outputs/AWS/dev/templates.sh delivery ../Delivery.json
bash outputs/AWS/dev/templates.sh stack ../base.json
bash outputs/AWS/dev/templates.sh operations project-g-synthetic-dev-Records-Test ../operations.json
bash outputs/AWS/dev/bundle.sh ../workers.zip
```

The Java 21 worker build reads the seven allowlisted synthetic inputs. It validates each digest and includes the reviewed audio and poster derivatives alongside the worker classes. The website answer service has [separate Java packages](#java-answer-service).

## Optional personal AWS sandbox

Use a separate personal account and a dedicated, short-lived CLI profile. The example account is fictional.
Replace it with the expected ID from your own account before running the commands. The supplied profile name
must start with `personal-`. Shared, production and default profiles are rejected. You may set
`GEE_BLOCKED_ACCOUNTS` to a comma-separated list of shared account IDs. A profile name alone cannot prove
the account is personal. The harness checks the actual account against your expected ID.

```bash
export GEE_AWS_PROFILE=personal-alex
export GEE_AWS_ACCOUNT=123456789012
export GEE_SANDBOX=alex
./gee plan
./gee deploy
./gee aws --smoke
./gee aws
```

**Costs and cleanup.** The plan reads identity and stack metadata. It summarizes create or update intent without
creating a change set. Deploying creates or updates `gee-personal-alex` in Canada Central. It packages only the
simulator module as inline code and creates a Lambda execution role with no attached permissions.
There is no public URL, S3 bundle bucket, API Gateway, Bedrock grant or database. Your CLI identity needs
CloudFormation read and deployment permissions, permission to manage and pass the new execution role, and
permission to manage and invoke this Lambda. Use permissions limited to the sandbox. AWS usage can incur charges.
Control-C stops the local processes. It leaves the sandbox available for the next run.

Remove the dedicated stack with the same profile, account and sandbox. Change the confirmation to match your slug.

```bash
GEE_CONFIRM_DESTROY=gee-personal-alex ./gee destroy
```

The launcher checks stack ownership, tags and resource types before reuse or deletion. A failed ownership or
resource check stops the operation. Investigate it in your personal account before retrying.
[CloudFormation deploy reference](https://docs.aws.amazon.com/cli/latest/reference/cloudformation/deploy.html) ·
[Lambda invoke reference](https://docs.aws.amazon.com/cli/latest/reference/lambda/invoke.html)

## Run checks

- **Command** — `./gee check`
  - **Scope** — Offline gateway, simulator, mocked personal AWS CLI, contributor web tests when present, and both site builders and disposable records when selected
- **Command** — `./gee local --smoke`
  - **Scope** — Starts actual HTTP listeners, verifies responses and exits
- **Command** — `./gee sam --smoke`
  - **Scope** — Exercises local HTTP and Lambda through Docker
- **Command** — `bash outputs/AWS/gee-com/ai/workers/build.sh --gateway`
  - **Scope** — Tests both [private answer handlers](outputs/AWS/gee-com/ai/README.md) and replays the gateway requests offline with JDK 21 and Bash
- **Command** — `GEE_SOURCE="$PWD/outputs" ./gee services`
  - **Scope** — Existing checkout’s account, worker, telemetry, answer and access checks with simulated AWS dependencies
- **Command** — `bash ci/check-release.sh ../GeeTestingPlatform`
  - **Scope** — Offline checks plus an exact revision check of the adjacent Git checkout
- **Command** — `./gee browser`
  - **Scope** — Chromium preview at 320 and 1280 pixels, with intercepted requests
- **Command** — `./gee test`
  - **Scope** — Offline checks followed by the 13 sibling contributor suites

For browser and full contributor tests use the complete GeeTestingPlatform checkout.
Use JDK 21 for services, tests and release checks. Browser tests require Node 24, `npm ci --ignore-scripts` and `npx playwright install chromium` in the test checkout.
The separate [source finder checks](https://github.com/Project-Gee-MH-Advocacy/GeeTestingPlatform/blob/main/modules/README.md)
need separate checkouts, including the `GeeLargeLanguageModelPrompts` and `GeePrivacySafeguards` repositories. Run those from GeeTestingPlatform. To exercise the release launcher
offline, use `bash outputs/AWS/prod/publish.sh --offline`. This makes no deployment request.

The bundled snapshot is sufficient for `check` and all three runtime modes.

The paused [GitHub Actions workflow](.github/workflows/local-development.yml)
checks the backend simulator, browser preview and local SAM. In parallel, it calls the [complete contributor suite](https://github.com/Project-Gee-MH-Advocacy/GeeTestingPlatform/tree/ded99b721e5ae5454efcc6d34b0dbd4743d4619a)
and the source finder integration checks using the same pinned revision as the preview. The shared jobs run on fictional fixtures. The local job exercises this checkout.
The release job runs the pinned checkout checks against the same backend revision.
All four jobs have read-only repository access and use no deployment secrets.
The preview requires no private application sources. Use the [SAM template](dev/template.json) only for the
development simulator. The deployment script validates and packages that template separately from application releases.

## Java agent checks

[GeeRpcFormat 1.0.0](agent/GeeRpcFormat/README.md) validates messages, asset metadata and evidence references.
The DEV adapter accepts the original scenario-only input and explicit v1 requests. The public website
uses topic codes and its own answer contract. Keep those entry points separate.
[GeeAgentBusinessLogicImpl](https://github.com/Project-Gee-MH-Advocacy/GeeAgentBusinessLogicImpl) selects prompts, drafts an answer
and checks evidence. The [handler](agent/README.md) owns the Lambda request, worker pool, fictional adapters
and aggregate counts. Use [JDK 21 and the required tools](agent/README.md#1-build-and-test) from this repository’s root.

The business logic and complete agent builds use the Java sources, tests and prompt catalogue pinned in
[sources.lock](agent/sources.lock). The RPC-only build and contributor preview work without that access.

- **What to check** — Dependency list
  - **Command** — `bash agent/scripts/test-lock.sh`
  - **Expected result** — Six invalid source lists rejected, no JDK required
- **What to check** — RPC format only
  - **Command** — `bash agent/build.sh --rpc-only`
  - **Expected result** — 538 checks across 20 schemas and a digest for `GeeRpcFormat.jar`
- **What to check** — Business logic only
  - **Command** — `bash agent/build.sh --logic-only`
  - **Expected result** — Isolated tests and a digest for the business logic JAR
- **What to check** — Complete DEV agent
  - **Command** — `bash agent/scripts/test-build.sh`
  - **Expected result** — Three JARs, asset fixtures, 17 legacy requests, 24 v1 cases and failed-upgrade recovery

The [Java workflow](.github/workflows/agent.yml) remains disabled. These tests use fictional records.

## Five-minute production health checks

The [health stack](monitoring/stack.cjs) runs separately from releases and GitHub Actions.
Once deployed, EventBridge Scheduler invokes a small Lambda at minutes 01, 06, 11 and so on, UTC.
The [canary](monitoring/canary.cjs) checks the public site and the shared visitor counter.

- **Check** — Home
  - **Passing result** — The homepage contains the chat controls and a valid public catalogue revision.
- **Check** — Rights
  - **Passing result** — `/rights` contains the classic reader. If the V21 guide is present, its compressed content must decode and match the digest in the page loader.
- **Check** — Answer service
  - **Passing result** — `POST /gee-answer` with the homepage revision and the literal body `status` returns HTTP 200 and exactly `{"state":"ready"}`.
- **Check** — Visitor count
  - **Passing result** — The homepage contains a formatted total. A subsequent `GET /visitor-count` on both `projectgee.com` and `www.projectgee.com` returns HTTP 200, plain text, `no-store` and an equal or higher total.

Entry page loads increment the shared total as they happen. Visible Project Gee tabs refresh the
display every five seconds. Our Stats shows the time of the last successful check on that device.
The five-minute checks never increment, reset or backfill the counter. Zero new visits is normal.
The health log reports `badge`, `visitors` and `visitorsWWW` separately. Retired founder aliases serve a move notice and are excluded.
No counts or page contents are logged by the probe.

For the rights guide, the classic page still has a 1 MiB limit. Only the V21 guide can use up to 256 KiB of additional Base64 text. The check limits decompression to 512 KiB and looks for the main content and script without running any page code. An `oversize` result means the response exceeded a byte limit. A `guide` result means the reader or embedded guide failed validation. Confirm two consecutive scheduled passes after a release.

If readiness returns 403 during a release, the probe reads the homepage again immediately,
then at 18 and 40 seconds from the start of the run if needed. It retries `status` **once**
only after validating a different public revision. A healthy recovery logs `initialResult` as
`http-403`, `retried` as true and `result` as `ok`. A missing update or failed retry still
fails the run. The visitor checks run once.

All page reads use prefetch headers to avoid counting visits. No page scripts execute. The probe
sends no questions, cookies or credentials. Readiness does not test answer quality or generate model
output. Keep the separate model probe and the disabled six-hour preview unchanged.

Run `./gee check` and `bash monitoring/test-cli.sh` offline. To inspect the template, run
`node monitoring/stack.cjs`. The [operator script](monitoring/health.sh) requires Node.js 24, Bash, jq,
OpenSSL and AWS CLI v2 with the production profile selected. It checks the account before changing
only the `project-gee-com-health` stack in `ca-central-1`. AWS usage charges apply.

1. Run `bash monitoring/health.sh deploy` to deploy and run one live smoke check.
   On first deployment the alarm has no recipients. To route alarm and recovery events, set
   `GEE_HEALTH_TOPIC` to an approved, existing SNS topic ARN in the same account and region before deployment.
2. After two scheduled runs, use `bash monitoring/health.sh verify` for health only. It requires the enabled
   schedule and the named CloudWatch alarm in `OK`. The latest two scheduled ticks since deployment must be
   300,000 ms apart, with the newest less than 390,000 ms old. Every attempt at either tick must report
   `ok: true` and `result: "ok"` with a nonnegative whole number of milliseconds (`ms`) for each of
   `home`, `rights`, `answer`, `badge`, `visitors` and `visitorsWWW`. A manual check cannot count.
   Missing or disabled direct notifications produce a warning without failing this health check.
3. Before launch, run `bash monitoring/health.sh verify-launch`. It also requires enabled actions with
   configured SNS topics in the same account and region for both alarm and recovery. Both commands hide
   destinations. If the check fails, review the alarm configuration privately. Confirm delivery and
   acknowledgement separately with an approved alarm and recovery drill. Neither command sends an alert.
4. Check the `project-gee-com-health` alarm for two consecutive five-minute periods with a failed or
   missing probe or a counter error. If reads pass but the count looks frozen, check
   `ProjectGee/PublicWeb` → `CounterFailures` for site `ProjectGee`. This metric also
   covers failed increments. A successful read alone cannot prove that writes are working.
   Inspect `/aws/lambda/project-gee-com-health` for the affected step, result and latency in milliseconds.
   Logs expire after seven days. When a homepage check fails, answer readiness is marked skipped.
   Missing runs warrant checking Scheduler delivery and Lambda throttles. The new alarm may start in
   ALARM until metrics arrive. To roll back, redeploy the last verified monitoring revision.

## Release verification

### Migration records

GitHub recorded the deletion of `GeePrivateBackend` on 31 December 2026 (Vancouver time). Preserve older clones, including their `.git` directories and remote-tracking branches. They may contain additional history.

**Markdown prompts.** The [prompt index](PROMPTS.md) lists the current files merged from `refactor/markdown-prompts`.
The [recovery branch](https://github.com/Project-Gee-MH-Advocacy/GeeBackendService/tree/recovery/markdown-prompts-ff5b4f4) preserves an earlier snapshot for historical comparison.
[Review the 79 changed files](https://github.com/Project-Gee-MH-Advocacy/GeeBackendService/commit/3df34dd6d93b6c14315160b3240cd86446444a99) against the recovered base. Both Git trees match the originals, including file modes. The recovery commits have new IDs. Keep the snapshot separate from `main` and `production`.

- **Revision** — Base
  - **Original commit** — `68398e4ff8805d89ad07c3fff76c2e633c9a91be`
  - **Recovered commit** — [`43708f0`](https://github.com/Project-Gee-MH-Advocacy/GeeBackendService/commit/43708f09f525be3dc1b6730c899f5bc48be9adce)
- **Revision** — Prompts
  - **Original commit** — `ff5b4f4e29369d4f444287eb6bf6306ac19b1d8a`
  - **Recovered commit** — [`3df34dd`](https://github.com/Project-Gee-MH-Advocacy/GeeBackendService/commit/3df34dd6d93b6c14315160b3240cd86446444a99)

Verify the snapshot from a clone of **GeeBackendService** without switching branches.

```bash
git fetch --no-prune origin refs/heads/recovery/markdown-prompts-ff5b4f4
git rev-parse 'FETCH_HEAD^1^{tree}' 'FETCH_HEAD^{tree}'
git diff --shortstat FETCH_HEAD^1 FETCH_HEAD
```

The base tree is `40589325e1131ae23f098006785329db65812353` and the prompt tree is `75dc989c41891241d5af83f7a083a3ed2e8cb414`. The diff contains 43 new files and 36 modified files, with 4,731 insertions and 1,712 deletions.

- **Reviews and releases.** The former repository held 14 pull requests. The chat recovery fix from PR 14 arrived here under a different commit. Historical run numbers refer to the retired repository.
- **Release access.** Use the [website workflow](#website-promotion) for the patient site. Keep the four legacy workflows off.

### Verify the application

The website's [Java 21 gateway](#java-answer-service) sends drafting to `gee-find-answer` and verification to `gee-fact-check`.
The two private Java 21 functions require a [versioned worker package](outputs/AWS/gee-com/ai/README.md#package-for-a-release).
The [Java DEV agent](agent/README.md) tests fictional scenarios with
a simulated model. The [contributor preview](#start-a-contributor-preview) uses a separate simulator.
A passing result in one path does not exercise the other two.

The [local development workflow](.github/workflows/local-development.yml) and the original release workflows remain disabled.
Start in a clean checkout with fictional fixtures. Run `bash ci/check-release.sh` for the Java 21 archive, stage and promotion checks. The offline template checks cover structure and references. They do not verify cloud configuration or permissions.
Run `./gee browser` with the [browser dependencies](#run-checks). To check the complete local site adapters, run
`GEE_SOURCE="$PWD/outputs" ./gee check`. Keep private fixtures, reports and build outputs off GitHub.

Keep Actions enabled here for the two DEV workflows and [contract publication](#public-ai-contract). The four legacy workflows stay disabled manually.
Never toggle repository permissions when publishing. Use main pushes without skip-CI directives for DEV
changes. The migration pause ended on 1 January 2027 UTC. The former public repository has been deleted.

Run `node ci/check-dev-identity.cjs` offline without AWS credentials. The shared [identity check](ci/check-dev-identity.cjs)
checks the workflow files for the private-repository guard, immutable IDs, main branch, deployment guards
and AWS trust policies. It does not query live repository visibility. Keep full SHA pinning
and the five required action revisions on the allowlist. Both DEV builds skip while this repository is public.
If a push otherwise qualifies but runs neither workflow, check the
[settings audit](https://github.com/Project-Gee-MH-Advocacy/GeeTechnicalDocumentation/blob/main/documentation/scripts/check-actions-pause.sh),
the changed paths and commit message. Only after resolving the cause, use **Run workflow** on main to reconcile.

**If Actions turns off again** · On 1 January 2027 UTC the GitHub security log showed browser
changes to the repository policy (`repo.update_actions_settings` with `new_policy=none`).
The two workflow definitions still showed active. The log did not identify who operated the browser.
Review both levels of settings. Keep only the two DEV definitions and contract publication active,
require full commit SHAs and allow only the five exact action revisions already in use. Check the
current main revision for missed DEV changes. A disabled repository cannot run its own recovery job.

After the settings were restored, a second main push (`afc71bab`) automatically ran
[DEV web](https://github.com/Project-Gee-MH-Advocacy/GeeBackendService/actions/runs/53076412779)
and [DEV workers](https://github.com/Project-Gee-MH-Advocacy/GeeBackendService/actions/runs/53076412769).
Both verified the running packages without rewriting unchanged stacks.

Keep original images and attribution for publication. The preview uses copies without image metadata.
Review each new source path individually. The `outputs/` ignore rule protects untracked files such as
local records and generated data. Never add that entire directory.

When enabled, [Production preview](https://github.com/Project-Gee-MH-Advocacy/GeeBackendService/actions/workflows/production-preview.yml) checks the served landing page, style sheet and logo every six hours.
It also runs on changes to the monitor on main and on manual request. The browser tests 14 synthetic replies at each of two widths
offline. The run summary and seven-day numeric report show the results. Latency measures local preview responses.
GitHub does not update CloudWatch or automatically synchronize later CodeCommit changes.

### Public AI contract

Edit [the source Markdown](outputs/Gee-Operating-Contract.md). Leave the version in the title and in
the closing line alone. On a push to `main`, the [workflow](.github/workflows/public-contract.yml)
increments the last number once for a change to the text, including whitespace. An editor who already
advanced both labels gets no extra bump. Keep the two labels consistent. A rollback of the text gets
a new number. A retry, an unrelated push or a repair to the public copy keeps the current number.

The numbering job uses the built-in GitHub token to commit only the labels and
[edition record](ci/public-contract/edition.json). Only this job receives permission to write
commit statuses. It checks the contract body and receipt, compares GitHub's tree with the
local result and verifies the sole parent before posting `Gee / merge tests` on the generated
commit. A failed status stops publication. If main advances, the job rebuilds from the new
parent and checks again. Pull the bot commit before editing again. Only a matching, numbered file reaches
[the public copy](https://github.com/Project-Gee-MH-Advocacy/GeeTechnicalDocumentation/blob/main/GEE-OPERATING-CONTRACT.md).
The publisher checks for exactly one regular file on each try. It accepts
`GEE-OPERATING-CONTRACT.md` at the guide root or the old `contract/Gee-Operating-Contract.md` path.
The hourly check covers skipped or missed runs. When push boundaries are unavailable, it counts
outstanding contract edits along the main branch’s first-parent history. Direct edits to the copy
will be replaced. Feature branches and private source repositories cannot publish.

The documentation rule exempts all write-enabled deploy keys, including future keys.
Keep the sync key as the only write-enabled deploy key. The copy job checks that the
contract is the sole changed file before updating the documentation repository.

Run `bash ci/public-contract/test.sh` for offline checks. From an up-to-date checkout, run
`node ci/public-contract/number.cjs --preview` to see the proposed version and SHA-256 of your edit.
For an AI service release, review the text and update the independent operating contract checksum
in [Stack.java](outputs/AWS/gee-com/ai/Stack.java) for those numbered bytes. The bot cannot approve or
deploy a release. Keep the synthetic fixture ID stable across editions.

To retry, run [Publish public AI contract](https://github.com/Project-Gee-MH-Advocacy/GeeBackendService/actions/workflows/public-contract.yml)
on main. The separate publishing job uses the main-only `public-ai-contract` environment.
Its `CONTRACT_DOCS_KEY` has repository-wide write access to GeeTechnicalDocumentation. The script
checks the single changed path before a fast-forward push and verifies both remote files afterward.
Neither job has AWS access. Invalid input leaves the last published copy intact.

### GitHub Actions for DEV web

The [DEV web workflow](.github/workflows/dev-web.yml) requires a private repository. Its push trigger watches `main` for changes to
`outputs/AWS/Dev.json`, `ci/dev-web/`, the shared identity check or this workflow.
[Push run 53075828400](https://github.com/Project-Gee-MH-Advocacy/GeeBackendService/actions/runs/53075828400)
passed nine web tests and verified the unchanged live digest, signed HTTP 200 and anonymous HTTP 403.
The embedded Node.js application is separate from the public websites, the Java agent,
personal SAM and the synthetic processing workers. CodeBuild and CodeCommit are outside this path.

1. The build runs the offline release checks, exercises the actual inline handler with fictional requests
   and builds `index.js`. Reproduce with Node 24 and JDK 21 using `bash ci/check-release.sh` and
   `node ci/dev-web/build.cjs "$(mktemp -d)/index.js"`. No AWS credentials are needed.
2. Only a successful build permits the deploy job to use GitHub OIDC. The [trust policy](ci/dev-web/trust.json)
   limits the role by repository and owner IDs, branch and workflow name. The [permissions](ci/dev-web/permissions.json)
   scope writes to the existing private stack and its web function through CloudFormation.
3. The deployer checks the identical source digest at the same commit, the branch head, IAM URL protection
   and live code against the deployed template. Only `Resources.Web.Properties.Code.ZipFile` changes.
   If the code matches, it skips the update and repeats verification.
4. Verify the downloaded Lambda ZIP hash, its `index.js` contents, unsigned HTTP 403 and signed HTTP 200.
   CloudFormation handles failed updates. On a failed post-update check the job attempts to restore
   the prior template if the deployed code still matches this run. Inspect stack events and the running
   function before retrying. Never force past drift or enable legacy jobs to fix a failure.

**Verified 31 December 2026 UTC** · Historical Push run 53058665903
built and deployed revision `993bc8b0`. The running handler matched the build SHA-256
`d7162030b99ad4a0f7f0919f2880d493e7ce3a934426c6825469c857549fd1f3`. Both HTTP checks passed.
An earlier attempt rolled back because CloudFormation could not read the runtime role.
Keep the scoped runtime role and key metadata permissions in the deployment policy.

**Repeat verification · 1 January 2027 UTC** · Historical Push run 53069272120
passed all nine DEV tests, confirmed the same live digest and repeated both HTTP checks without a stack write.
CloudFormation returned nine punctuation characters as question marks for the December template.
The workflow accepts this historical representation only for the exact verified December Lambda digest
and matching substitution pattern. Rollback uses the verified live source. New template submissions
escape non-ASCII characters in JSON and verify the stack source again after updating.

Keep the trigger paths in mind. Public website edits and documentation-only pushes do not deploy this app.
A commit that skips GitHub CI also skips the push trigger. Manual runs enforce the same repository visibility check.

### GitHub Actions for DEV workers

The [DEV worker workflow](.github/workflows/dev-workers.yml) requires a private repository. Its push trigger watches `main` for changes to
worker inputs, tests, packaging, deployment code, the shared identity check or this workflow.
[Push run 53075828422](https://github.com/Project-Gee-MH-Advocacy/GeeBackendService/actions/runs/53075828422)
passed six deployment and eight processing tests. All seven live fixture checks passed without a stack write.
Both push runs used revision `c59a1749` on 1 January 2027 UTC.

1. With JDK 21 and Node, run `bash outputs/tests/services.sh processing` and
   `node --test ci/dev-workers/test.cjs`. Follow the [bundle guide](outputs/AWS/dev/README.md).
   The build job uploads one synthetic ZIP for one day and passes its digest and artifact ID to deploy.
2. Only deploy receives the short-lived [AWS identity](ci/dev-workers/trust.json).
   Its [policy](ci/dev-workers/permissions.json) limits writes to the DEV build prefix and synthetic stack.
   Check the main revision, archive digest, encrypted object version, current code and queue counts.
   A busy queue blocks an update. Keep new synthetic jobs on hold during runtime changes.
3. CloudFormation updates the code, runtime and handler of Text, Image, Audio and Video in place.
   The [deployment script](ci/dev-workers/deploy.cjs) compares each live hash with the tested ZIP and
   invokes each Java worker with `{"deploymentCheck":true}`. Expect 2 text, 1 image, 2 audio and 2 video
   fixtures. Checks run in memory without writing records or starting transcription.
4. Identical deployments repeat verification without updating the stack. On a failed update, inspect
   CloudFormation rollback events. A failed live check attempts to restore the previous template only
   if the stack still matches this deployment. Check live hashes before retrying. Never bypass drift checks.

**Verified 1 January 2027 UTC** · Historical Push run 53073206988
migrated all four consumers from Python to Java 21. All eight processing cases and six deployment tests passed.
The live functions matched SHA-256 `f9003f71b449341d4b026a24f52e73df3bb855a6a866c7c12013e7f688f09564`.
All seven fixture checks passed. Keep CloudFormation read access to the object key metadata and the
two existing notification rules. Missing access caused earlier rollbacks. Run the [settings audit](https://github.com/Project-Gee-MH-Advocacy/GeeTechnicalDocumentation/blob/main/documentation/scripts/check-actions-pause.sh) before any future release.

Historical Repeat run 53073396773
verified the unchanged ZIP and all seven fixtures without writing the stack.

### Manual AWS DEV verification

**Historical procedure.** This earlier synthetic
build remains separate. Do not start it as a prerequisite for DEV web.

The Canada Central synthetic build is independent of GitHub Actions. A GitHub push does not copy a change
into CodeCommit. The manual path publishes a candidate to the private AWS source branch and produces a
verified build artifact. It ends before deployment. Keep Actions, source polling and automatic triggers off.

**Read-only check.** In `ca-central-1`, use `project-g-synthetic-dev` for the CodeCommit repository,
CodePipeline pipeline and CodeBuild project. For an existing run, start at step 3. Do not start a new run
just to verify a previous one.

1. For an approved DEV change, read the current CodeCommit `dev` head with `GetBranch`. Compare the reviewed
   files against that revision. Apply only the agreed source changes and fictional fixtures. Exclude local
   records, credentials and generated reports. Use `CreateCommit` with that exact `parentCommitId` and
   `branchName=dev`. If the branch moves, review the new diff before retrying. Record the returned AWS commit ID
   separately from any GitHub SHA.
2. For an approved build, call CodePipeline `StartPipelineExecution` with one `sourceRevisions` entry.
   Use `actionName=Source`, `revisionType=COMMIT_ID` and the full CodeCommit ID as `revisionValue`.
   Save the execution ID. CodeBuild takes its input from CodePipeline.
3. Look up that execution with `GetPipelineExecution` and `ListActionExecutions`. Require successful
   `Source` and `Verify` actions. Compare the source revision with the recorded commit. Use the Verify
   action’s external execution ID with CodeBuild `BatchGetBuilds`. Require `SUCCEEDED` and an exact
   `resolvedSourceVersion` match. For historical runs, use the recorded revision even if the branch has advanced.
4. Follow the Verify action’s `VerifiedDevBundle` location. Check the object with S3 `HeadObject` for nonzero
   length and KMS encryption. Inspect the buildspec at the AWS revision for the expected inventory.
   Object metadata alone cannot establish individual file contents. Stop on a mismatch or missing evidence.

**Verified example · 31 December 2026 UTC.** CloudTrail recorded `CreateCommit` at 22:26:48 and a pinned
`StartPipelineExecution` one second later. Execution `e4e055d2-7d82-494a-8a79-23eadfee039e` and CodeBuild
#360 both succeeded on `e2640749747e7c6ad0a6ba03a14f57e5025a0577`. The encrypted object was 84,936,422 bytes.
The AWS buildspec declared nine files. The GitHub [candidate buildspec](outputs/AWS/dev/buildspec.yml)
also lists the gateway, worker and web runtime JARs. This execution gives no assurance about those archives, a running DEV service,
the live model or either public site. Verify any deployment separately against the target stack and artifact.

### AWS DEV deployment after CodeBuild

**There is no verified handoff from CodeBuild to the DEV web application.** In Canada Central on
31 December 2026, the pipeline ended at `Verify`. The buildspec at the revision used by build #360
contained no deployment command. The default EventBridge rules showed no matching build or pipeline
completion trigger. The artifact bucket had no notification configuration. Keep the build output
private. Do not use the worker ZIP as a web application package.

The deployed resources tell two separate stories. All times below are UTC on 30 December 2026.

- **Time** — 22:12:11–22:13:19
  - **Target** — `project-g-dev`
  - **Deployment evidence** — CloudTrail recorded a browser-initiated CloudFormation `CreateStack`. The deployed template supplies inline `Code.ZipFile` for the Node.js 24 `Web` Lambda. The function URL requires AWS IAM. The stack remained at `CREATE_COMPLETE`.
- **Time** — 23:27:15–23:27:47
  - **Target** — `project-g-synthetic-dev`
  - **Deployment evidence** — An encrypted ZIP appeared in the stack bucket. An AWS CLI `UpdateStack` at 23:27:18 updated the Python 3.12 Text, Image, Audio and Video functions from that S3 key.
- **Time** — 23:28:27–23:28:55
  - **Target** — Synthetic processing roles
  - **Deployment evidence** — A second `UpdateStack` changed four IAM roles. It did not replace the worker code.
- **Time** — 23:43:49
  - **Target** — Synthetic delivery
  - **Deployment evidence** — CodePipeline was created after both deployments. Its artifact cannot be the source of either observed deployment.

**Read-only verification for a later candidate**

1. Record the pipeline execution, resolved source revision and artifact location as described above.
   Check CloudTrail for `CreateStack`, `UpdateStack`, `ExecuteChangeSet` and direct Lambda code changes
   after the build. Correlate the target with CloudFormation stack events. A role update alone is insufficient.
2. Use `GetTemplate` and `ListStackResources` on the target stack. For `Web`, compare the deployed inline
   source with the reviewed application revision in a private workspace. Check the function URL authorization
   separately. The stack template has no input for `VerifiedDevBundle`.
3. For workers, resolve the template's S3 bucket and key. Check the object with `HeadObject` and compare
   each function's `GetFunctionConfiguration` result with the intended ZIP digest. Decode `CodeSha256`
   from Base64 before comparing with hexadecimal SHA-256. All four deployed functions matched
   `build/b8eb18d516e2fd1ec822b27ad817c886178c847439a1e9578811f2c53576eb00.zip`
   and reported 78,669,298 bytes, matching the object size. The template pins a key without a version ID.
4. Confirm `Active` and `Successful` on the affected functions and run an authorized fictional smoke test
   before declaring application readiness. Without a matching target change, record **build verified,
   deployment unconfirmed**. This read-only audit did not exercise the application.

A repeatable deployment of the current web candidate still needs a reviewed web template or package
and an approved change to the target. The historical stack creation is not a release procedure for
the current websites, the Java agent or the personal SAM sandbox.

## Website promotion

Use [Release Project Gee website](.github/workflows/website-release.yml) for page-only changes.
This workflow runs only on an owner dispatch of the current protected main commit.
It leaves the answer service, site runtime, founder site and DEV jobs alone.

1. Check the entire main revision, including shared chat and media changes. Record the current
   page key, answer revision, rollback operator and observation window in the private release record.
2. Run `gh workflow run website-release.yml --ref main -f reviewed_sha="$SHA"` with the full reviewed
   commit. Leave approval blank. Inspect the run and confirm the production step reports `inspect`.
3. Alpha reads back all four assets. Gamma verifies the same bytes over 24 reads.
   Require zero errors, p95 at most 5000 ms and maximum at most 10000 ms.
   Unprivileged browser jobs test the readbacks. Only public website assets enter GitHub artifacts.
4. The production check compares the exact stack template, both live catalogues, answer revision,
   gateway and storage controls. It cannot write with the inspection session policy.
   A changed catalogue needs a paired gateway release. Never substitute a revision manually.
5. After separate publication approval for the complete commit, start a fresh run with the same
   SHA and `-f "approval=PUBLISH $SHA"`. This repeats both stages before publication. Stop if main
   moves. Verify both hosts, fresh and open tabs and the health checks after the switch.
   Use the [rollback procedure](outputs/AWS/gee-com/deploy/README.md) if needed.

The old launcher and ten-file archive belong to the retired private repository.
Do not enable them or upload private reports to the public repository.

Reconcile release fixes into `main` before selecting a new candidate. The `production` branch records
release source history. A Git comparison alone cannot confirm the deployed gateway, workers or page.
Compare the released artifact digests and catalogue revision with the serving versions separately.

### Check for release changes missing from main

From a full clone with both remote branches, refresh the references and inspect the history before packaging.

```bash
git fetch origin main production
git rev-list --left-right --count origin/production...origin/main
git log --left-right --cherry-mark --oneline origin/production...origin/main
```

The first count is unique to `production`. The second is unique to `main`. A first count of zero
means every release commit is reachable from `main`. The second count can grow while development continues.
For a nonzero first count, compare the affected files at both tips. A fix applied twice can have two
commit IDs. Preserve any release-only changes and use a merge commit to retain both parents.
Recheck the counts after the merge. Keep promotion and AWS verification separate from this Git check.

### Legacy promotion gates

This procedure is inactive. Resume only after explicit owner approval and validation of a fresh candidate.

[Promote verified websites](https://github.com/Project-Gee-MH-Advocacy/GeeBackendService/actions/workflows/verify-package.yml) is paused. Its verification job requires a private repository and still checks for the retired `GeePrivateBackend` identity.
It checks the original run, attempt, commit, archive digest and ten filenames. Every stage downloads that same verified package.
Only the four website assets reach the stage buckets. The worker bundle, reports and infrastructure templates stay private.
Alpha runs the gateway unit tests and replays the Java answer fixtures on the selected source revision.
It tests the returned patient page with Fact Checker and resource checks. Gamma runs the Java monitor and browser
harness against its own readback. The public preview has a separate schedule and retrieves only three assets.

- **Order** — 1
  - **Destination in ca-central-1** — `project-gee-web-alpha`
  - **Gate** — Write four immutable objects, read them back, then run unit, Fact Checker, route and browser integration checks.
- **Order** — 2
  - **Destination in ca-central-1** — `project-gee-web-gamma`
  - **Gate** — Run a browser harness on the staged pages and 24 paced reads against private storage. Require zero errors, p95 at most 5 seconds and every read at most 10 seconds.
- **Order** — 3
  - **Destination in ca-central-1** — `prod`
  - **Gate** — Only a separately confirmed manual run can update the selected sites. Require the same digest, current main, matching production templates and answer gateway, encrypted versioned storage, conditional writes and public checks.

Alpha and Gamma use isolated, private S3 stacks. The browser tests run on the returned pages with simulated handlers. Gamma counts four initial readbacks and 20 further reads. Its load test measures S3 reads with three workers and at most four starts per second. It sends no traffic to either public site or a live model.

### Enable AWS stages

Without the repository variable `GEE_TEST_STAGES_ENABLED=true`, the two jobs are explicitly labelled **rehearsal**. They run the same unit, integration, harness and load commands on the verified package, with a Java in-memory storage simulator. Rehearsal timings measure the simulator. Rehearsals cannot authorize a release.

For a local rehearsal, use the verified archive directory and its `sha256:` digest in a shell without AWS credentials. Each command creates a new directory containing the four returned assets.

```sh
bash ci/release.sh rehearse alpha --folder ../verified-release --sha "$REVIEWED_GITHUB_SHA" --digest "$DIGEST" --output ../alpha
bash ci/release.sh rehearse gamma --folder ../verified-release --sha "$REVIEWED_GITHUB_SHA" --digest "$DIGEST" --output ../gamma
```

The AWS stages require both roles described below. An AWS failure stops promotion. The workflow never falls back to rehearsal after an AWS error.

### Release a reviewed revision

> **Important**
>
> The historical launcher and ten-file workflow are disabled. Use the manual website release above.

Use JDK 21 and Bash to check the launcher offline.

```sh
bash ci/dispatch.sh --scope both --offline
```

This checks the command syntax only. It makes no network calls and does not verify a build or deploy anything. For the local release tests, run `bash ci/check-release.sh`. The online `--check` option and the founder shortcut target the previous repository.

<details>
<summary>Previous promotion procedure, for reference only</summary>

1. Open the successful **Project Gee local development** push on main and copy its numeric run ID. Review the exact SHA and the media rights. Verify that the current production settings support this release.
2. Select **Run workflow** in **Promote verified websites** on main and enter the run ID. Leave **approval** empty to run Alpha and Gamma alone.
3. To promote a reviewed release, choose the site scope and enter `PUBLISH <full private GitHub SHA>` as **approval** on a fresh dispatch. The workflow repeats Alpha and Gamma and checks the digest again. The production job requires the configured `prod` environment and role. A rerun cannot publish.

The `kb` scope verifies that the two catalogues agree before publishing both complete sites. No launcher patches a live page or starts an AWS build.

</details>

### Stack lifecycle and recovery

The [test stack template](ci/stage-stack.yml) uses one account GitHub OIDC issuer and a different role per stage. Its trust policy requires the current repository and owner IDs, workflow name and `main` branch for access to the four release object paths. The template defaults to storage only. Set `EnableDeploymentRole=true` after authorizing short-lived GitHub access. Create Alpha first. If the account already has the provider, reuse it. Gamma always reuses it. Both buckets block public access, require TLS, version objects and expire releases after seven days.

The [production access stack](ci/production-access.yml) is `project-gee-web-prod`. It creates a short-lived release role and a versioned Lambda function. The existing site stacks keep their names. Set the `prod` environment to allow only the `main` branch, with no tags. Copy the stack outputs `RoleArn` and `SwitchFunctionArn` to environment variables `GEE_PROD_ROLE_ARN` and `GEE_SWITCH_FUNCTION_ARN`. Pin the function to its numeric version. No workflow stores an AWS key.

For a separately approved infrastructure update, build `bash ci/release.sh package-switch ../switch.jar` from the same checkout as the patient template. The package binds the exact bytes of `Site.yml` by SHA-256. Use the versioned object coordinates `SwitchBucket`, `SwitchKey` and `SwitchVersion` in the access stack. The switch accepts the exact Java template or the pinned six-parameter inline template. It preserves every parameter except `PageKey`. Only CloudFormation can replace the page reader under the stack-specific page path. The release role can invoke only the published numeric version. The website workflow verifies the answer revision and leaves the answer service unchanged.

**Founder promotion remains blocked pending a reviewed Java gateway handoff.** The [reviewed hashes](ci/founder-handoff.json) identify the previous portable and deployed Regional templates. Retain that pair until the new portable template and the exact deployed handoff have both been reviewed. The `founder`, `both` and `kb` scopes check both hashes before writing any assets. Local Alpha and Gamma rehearsals require no deployed template.

The operator confirms the exact commit in a manual dispatch. This is a single-operator confirmation. Configure required reviewers separately if available. GitHub can write only the release assets and request a patient page change through the pinned function. The function checks the existing stack, template, prior page and encrypted object hash before changing the page key. It reuses the existing template. A gateway or routing change requires separate review.

Review the failed stage before retrying. A post-write failure attempts to restore only object versions and stack changes owned by that operation. If ownership changed or automatic recovery fails, inspect the current versions and stack events with the release operator. Never replay a stale plan.

### Retrieve the verified package

Artifact retrieval also depends on the original repository identity. Keep it paused during the move.

When enabled, after a successful main push, [Promote verified websites](https://github.com/Project-Gee-MH-Advocacy/GeeBackendService/actions/workflows/verify-package.yml)
downloads the exact run's archive with read-only access and checks its digest and all ten files. Use an authenticated GitHub CLI and JDK 21
to repeat this check in a trusted checkout. Choose the reviewed **GitHub** SHA and the run ID from **Project Gee local development**.

```sh
bash ci/release.sh fetch-release --sha "$REVIEWED_GITHUB_SHA" --run-id "$RUN_ID" --output ../verified-release
```

The output path must be new. Keep the contents private. The legacy monitor and delivery templates describe AWS resources for compatibility.
Do not apply them to start a new schedule. Keep GitHub dispatches paused.
Treat production preview results from the former repository as historical evidence only.
Older AWS dashboards and local feeds may continue to display their last recorded value.

<details>
<summary>Migration history and source revisions</summary>

Both legacy build triggers are disabled. Submit new code and tests through GitHub.

- **Milestone** — Initial import
  - **Revision** — `4f82b75851d55887674e2e93ea1c2089e650643b`
  - **What changed** — Shared development snapshot
- **Milestone** — Follow-up
  - **Revision** — `06145b23671279b0780e185688dd0444ec3ea557`
  - **What changed** — Tree `74203892e5ba0d6cd5016efdbbffaa6c979ef788`
- **Milestone** — Test refresh
  - **Revision** — `47db6e508fb61df6fc6c36d8e6f4aff97b28784f`
  - **What changed** — 15 changed files, tree `dc19858ac93bb9e3d4ab113701c658e41fb22337`. Retained GitHub story edits and checked answer binding and both packed catalogue formats.
- **Milestone** — Guidance tests and application
  - **Revision** — `083f5a586e26277643209aed585dbf3a91b15b4f` through `c04835b112316389010c1526a02e71e5b904c405`
  - **What changed** — Matching changes to tests and application files
- **Milestone** — Last automatic CodeCommit snapshot
  - **Revision** — `8fdb199a16598e73ce27a02dcdae2b78dfc8fa18`
  - **What changed** — Search and filter controls. Original tree `f1cf259c5cf5ead178ef1f112046dd2529669177`.

</details>
