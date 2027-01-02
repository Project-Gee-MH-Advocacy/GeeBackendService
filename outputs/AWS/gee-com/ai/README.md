# Answer and fact-check routes

The browser sends a catalogue selection to `POST /gee-answer` for rights questions.
The [Java gateway](Answer.java) chooses the operation and supplies the evidence.
A status request invokes neither model handler.

- **Private Lambda** — `gee-find-answer`
  - **Entry point** — [FindAnswerHandler](workers/FindAnswerHandler.java)
  - **Accepted operation** — Draft a general, guided or follow-up answer with `answer_rights`. The IAM-only synthetic probe uses `submit_body`.
- **Private Lambda** — `gee-fact-check`
  - **Entry point** — [FactCheckHandler](workers/FactCheckHandler.java)
  - **Accepted operation** — Review a supplied draft against its evidence with `check_answer`.

## Everyday conversation

Greetings and basic replies run locally. Open-ended chat works without a browser model.
After the person chooses to send their message, the browser sends a separate
`chat/` request to the same endpoint. The request contains explicit consent, one
general message of up to 480 characters and at most three recent user and assistant pairs.
The browser keeps this context in memory. Clear or close chat to remove it.
Clearing or closing the chat also resets permission. Do not include real patient data in tests.

Both the browser and Java gateway screen the text. The versioned router accepts chat
only on enabled revisions. The gateway uses the ready Bedrock profile and a separate
`chat_reply` operation on `gee-find-answer`. It checks the response before
returning plain text. General conversation has no evidence score. Rights questions
continue to use the checked catalogue path. Neither path logs a conversation.
The forwarder never replays a request on another revision.

## Checked answers

The gateway calls each handler directly. Fact Check can review a supplied draft
without calling Find Answer. The [stack](answer-template.json) gives each handler its own
execution role and restricts model access to the approved profiles. Neither
worker can invoke the other or access the counter table. A single-slot stack connects
HTTP directly to its gateway. The two-slot stack uses [Router.java](Router.java) to pick one
gateway by revision. The router and gateway share a JAR and run under separate roles.

The gateway checks the route and revision before reading a result. It withholds
unverified answers on timeout, incomplete review, unsupported claims or a
mismatched reply. It never retries a review through the drafting function.

## Editing prompts

Edit the [Markdown instructions](prompts/runtime/) for drafting, review, follow-ups, tool fields and synthetic probes.
The [plain-language instructions](prompts/runtime/plain-language.md) apply only to rights answer drafts.
The [welcome notes](prompts/runtime/welcome-parts.md) simplify selected passages for the draft. The reviewer checks the original passages.
Each full instruction has its own file. Short fragments use named Markdown sections in the matching
`*-parts.md` file. The loader removes the heading and final newline. Java selects the variant and fills the slots.
Topic-specific hints, styles, practice questions and probe messages live in the [catalogue](prompts/catalogue/).
The corresponding JSON files refer to those sections by filename and heading. The build rejects missing,
duplicated and unused sections. Keep evidence, source identifiers and topic metadata in the JSON files.

The [operating contract](../../../Gee-Operating-Contract.md) supplies both the website and the gateway.
The website displays the whole file. The gateway keeps the title and sections 1–7 from Scope onward,
except for the app’s controls (4.1), source directory (7.1) and worked legal example (7.5).
These sections explain the interface and include real citations that could be mistaken for evidence.
Keep the numbered headings unique and in order. The build checks these boundaries.
The gateway appends the selected task to the shared rules for ordinary chat, rights drafts and fictional
tests. The separate reviewer receives its own instructions and the evidence for the proposed answer.

Keep shared rules in the contract and each output format in its task. Put the follow-up goal only
in the request’s `task` field. Section 8 shows the fixed replies that only the fictional probe needs
verbatim. The offline worker tests check each distinct system prompt for repeated sentences of
three or more words and repeated eight-word phrases, ignoring case, tags and punctuation.

The gateway JAR includes the Markdown instructions and resolved catalogue, so it needs no repository
checkout or network connection to load prompts. Run the compatibility check from the repository root
after changing a shared instruction.

```bash
bash agent/compatibility/check.sh
bash outputs/AWS/gee-com/build.sh test
```

## Verify locally

From the repository root, use Bash and JDK 21. The tests run locally with synthetic requests.

```bash
bash outputs/AWS/gee-com/ai/workers/build.sh --gateway
```

This runs the transport tests, simulates Bedrock and replays the gateway
fixtures through both packaged entry points. Each request must succeed on
its assigned handler and fail on the other before any model call.
Omit `--gateway` for the worker tests alone. Neither mode contacts AWS.

## Package for a release

```bash
bash outputs/AWS/gee-com/build.sh answer ../gee-answer
bash outputs/AWS/gee-com/build.sh sites ../gee-sites
```

Choose new directories for both builds. Verify `SHA256SUMS` against `gee-answer.jar`, `gee-workers.jar`,
`gee-answer.json` and `version.txt`. Keep both JARs in private versioned storage in `ca-central-1`.
The stack needs `Gateway` and `KeyArn` plus `CodeBucket`, `CodeKey` and `CodeVersion` for the gateway
and `WorkerBucket`, `WorkerKey` and `WorkerVersion` for the two private handlers. Each version is the
S3 object version ID. Keep the old object versions and the matching site for rollback.
Check that the two fixed function names are available on first deployment.
Both private handlers use the same versioned JAR and check its embedded
source digest at startup. Build the site, gateway template and workers from the
same checkout. Use the [deployment procedure](../deploy/README.md) and its fixed private verification check before serving
the updated site. A website-only release cannot install these functions.
