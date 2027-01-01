# Synthetic DEV workers

The four queue consumers use `Pipeline::handleRequest` on Java 21. Each consumer checks its own queue ARN, the record version, the malware scan result and the original file digest. A queue message carries only a job identifier and an object version. Processing stops at owner review. Role checks run again when a member opens a record.

## Automatic deployment

The [GitHub Actions workflow](../../../.github/workflows/dev-workers.yml) requires a private repository, so GitHub skips it while the source is public. Its deployment process
packages all four workers in one versioned ZIP. See the [runbook](../../../README.md#github-actions-for-dev-workers) for triggers,
IAM scope, checks and rollback. The deployment check uses only bundled fixtures. The operator commands
below are separate and never run during deployment.

## Run locally

From the repository root, put JDK 21 on `PATH`. The following commands use in-memory AWS doubles. They never contact a model or send mail.

```bash
bash outputs/tests/services.sh dev_mail
bash outputs/tests/services.sh dev_sonnet
bash outputs/tests/services.sh test_sonnet_watch
bash outputs/tests/services.sh chat_dev --policy-ci
bash outputs/tests/services.sh processing
```

Run one case by appending its name, for example `bash outputs/tests/services.sh processing.workstation`. The full service suite also runs these checks.

## Edit a DEV prompt

The [Markdown files](prompts/) mirror the [development fixtures](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/tree/main/prompts/development/fixtures) so the private build works offline. Keep both copies in sync. Use UTF-8 and write each field as a single paragraph on one line. Separate fields with a blank line.

- [Selection](prompts/selection.md), [library](prompts/library.md) and [probe](prompts/probe.md) each contain a single instruction.
- Each `library-*.md` contains a scenario and a question. Only the question appears on the button. The model receives both paragraphs joined with one space.
- Each `selection-*.md` contains a question followed by two options. [Rights](prompts/selection-rights.md) reuses the first options from notice, advisor and hearing, in that order.

The watcher ZIP includes the three instructions and three library scenarios. The six practice topics stay local. The offline checks pin the rendered requests in `DevTests` and `ChatTests`. Review text changes before updating those digests.

## Build the archive

Use a new destination. The builder compiles a fixed set of classes and verifies Java class version 65. It checks the digests in [fixtures.json](fixtures.json) and [media/manifest.json](media/manifest.json) before writing the ZIP. Each build prints its content-addressed object key.

```bash
key=$(bash outputs/AWS/dev/bundle.sh ../workers.zip)
bash outputs/AWS/dev/templates.sh stack "$key" ../workers-stack.json
bash outputs/AWS/dev/templates.sh stack ../storage-only.json
```

The first stack includes the four workers and their trigger resources. The second omits them. Rendering writes files locally. Supplying `FictionalDev.json` directly to CloudFormation requires the `WorkerArchiveKey` parameter. The archive must be present in the synthetic bucket under the printed key before deployment.

## Accepted inputs

Only the seven reviewed synthetic files can enter the pipeline. Text, PNG and the one-page training PDF use JDK code. The PDF reader accepts the pinned ReportLab fixture and copies its original page into the reviewed document. A different PDF layout needs a reviewed importer. Media processing uses the matching mono speech tracks and poster images from [media](media/). The silent video has no speech track. No native decoder is executed in Lambda.

To refresh the audio and poster assets after reviewing a fixture change, update the input digest and run `bash outputs/AWS/dev/operator.sh prepare-media /absolute/path/to/ffmpeg`. This optional local preparation step decodes media through stdin using a trusted FFmpeg installation. Review the new manifest and assets together. Ordinary builds and tests use the checked-in assets and need only JDK 21.

## Explicit operator commands

These commands access the synthetic AWS account through the `project-g-dev` CLI profile. Invoke them individually with `bash outputs/AWS/dev/operator.sh` followed by the command below. They are excluded from the offline test suite.

- **Command** — `sonnet`
  - **Effect** — Read the Canadian routing, quota, logging and activation state.
- **Command** — `deploy_sonnet_watch create` or `deploy_sonnet_watch update`
  - **Effect** — Upload the Java watcher archive and apply its isolated stack. The schedule can run fixed model prompts, send a notice to the tagged DEV mailbox and stop itself on success.
- **Command** — `integration ../receipts.json`
  - **Effect** — Submit or resume all seven jobs and wait for owner review.
- **Command** — `dev_records`
  - **Effect** — Exercise revisions and grants on a new synthetic desk.
- **Command** — `dev_batch`
  - **Effect** — Submit 100 drafts to a new isolated desk and verify that no grants appear.
- **Command** — `dev_speech`
  - **Effect** — Submit a fictional dialogue and check its speaker labels and timestamps.
- **Command** — `dev_operations`
  - **Effect** — Check dashboard and alert delivery, then run a backup.
- **Command** — `recovery`
  - **Effect** — Restore a temporary table and verify version rollback in object storage.
- **Command** — `vault_restore JOB_ID`
  - **Effect** — Restore a matching recovery point into a new temporary table and verify snapshots.

The live exercises can incur charges. The backup drills create and remove isolated resources. No operator command is required for the worker build.
