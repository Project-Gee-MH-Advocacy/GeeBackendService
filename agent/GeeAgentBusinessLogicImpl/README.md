# GeeAgentBusinessLogicImpl

[GeeBackendService](../../README.md) · [Agent guide](../README.md) · [Local checks](../../README.md#java-agent-checks) · [Technical documentation](https://github.com/Project-Gee-MH-Advocacy/GeeTechnicalDocumentation/blob/main/README.md#java-development-stack)

**Private Java 21 package · DEV** · [Java entry point](src/main/java/com/projectgee/businesslogic/GeeAgentBusinessLogicImpl.java)

The backend gives this package a typed selection and a catalogue. It gets back a verified answer or
an outcome without text. The package chooses the prompts, requests one draft and checks the evidence.
The backend owns the Lambda event, worker pool, cancellation signal and metrics delivery.

[Run locally](#run-the-package-by-itself) · [Follow a decision](#how-a-decision-is-made) · [Change a rule](#change-and-verify-a-rule)

## Run the package by itself

From the GeeBackendService root with JDK 21 and the [build tools](../README.md#1-build-and-test), run

```bash
bash agent/build.sh --logic-only
```

Expect `GeeAgentBusinessLogicImpl checks passed` and a digest for `agent/build/GeeAgentBusinessLogicImpl.jar`.
The JAR includes [GeeRpcFormat](../GeeRpcFormat/README.md), the pinned orchestrator, Fact Checker, rendered prompts and three public source revisions.
The RPC schemas check the generation request, review request and returned audit before the Fact Checker verifies the evidence.
It runs without backend or telemetry classes. The build reads those three public dependencies from GitHub
or from the local clones under `GEE_SOURCES`. Tests use fictional passages and a simulated model.

## How a decision is made

```mermaid
flowchart TD
    accTitle: Verify a selected answer
    accDescr: The private backend passes a selection. Current evidence, review and the Fact Checker must all agree before text can return.
    A["Backend selection"] --> B{"Current evidence?"}
    B -->|Yes| P["Select pinned prompts"]
    P --> R{"Generation request passes v1?"}
    R -->|Yes| C["Draft once"]
    R -->|No| H
    C --> D{"Valid citations?"}
    D -->|Yes| E["Review cited originals"]
    E --> V{"Review and audit pass v1?"}
    V -->|No| H
    V -->|Yes| F{"Fact Checker accepts and time remains?"}
    F -->|Yes| G["Return READY with evidence"]
    B -->|No| H["Return outcome only"]
    D -->|No| H
    F -->|No| H
```

Create `GeeAgentBusinessLogicImpl` with a caller-owned bounded executor and one total duration.
Call `run(selection, sources, cancelled, observer)` with a confirmed selection, trusted topic labels,
catalogue, separate [draft and review callbacks](src/main/java/com/projectgee/businesslogic/AnswerModel.java),
a cancellation signal and an event observer. Keep both signals nonblocking. Only the caller closes the executor.

The model callbacks receive the remaining budget. A review sees only cited originals. The Fact Checker verifies
the draft against the full evidence for the selected edition. For example, a passage about maps at the
welcome desk cannot support a promise of postal delivery, even when the reviewer approves it.
The result is `UNAVAILABLE` with no draft or verdict. Keep prompts, passages and drafts out of logs.

## Change and verify a rule

For a citation change, edit [DraftGenerator](src/main/java/com/projectgee/businesslogic/DraftGenerator.java)
and add a synthetic case in [BusinessLogicTest](src/test/java/com/projectgee/businesslogic/BusinessLogicTest.java).
Check the isolated package, then run `bash agent/scripts/test-build.sh`. The full build compiles the
backend against the tested JAR and exercises the Lambda contract. It also checks that the package
builds with the backend sources absent and that all three artifacts survive a bad prompt checksum.

To recover, restore the reviewed package, [source pins](../sources.lock) and [prompt hashes](../prompts.sha256)
together. Rebuild the JARs and compare digests before use. Report failures in the private backend repository
with the revision, check name and fictional scenario. Keep GitHub Actions paused.
