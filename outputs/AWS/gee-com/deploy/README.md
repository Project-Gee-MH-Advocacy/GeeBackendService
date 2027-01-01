# Updating ProjectGee.com

Run these steps from the gee-com directory. The two DEV workflows do not publish production.
Use the current deployed templates and versioned S3 objects. Never paste live identifiers into source.
Serialize operations and compare the two stacks’ last update times, parameters and served page before each change. Stop and rebase if another release has changed them.

## Website

Use the deployed web template and change only PageKey. The reader role path includes PageKey.
CloudFormation creates a replacement with access to exactly one page, updates the handler’s role and page together, then retires the previous reader. Expect a Reader replacement and a Handler modification. Do not proceed with an in-place reader policy rewrite.
See [AWS role path update behavior](https://docs.aws.amazon.com/AWSCloudFormation/latest/TemplateReference/aws-resource-iam-role.html#cfn-iam-role-path).
The production stack uses the existing inline handler. Preserve it for page-only changes. The repository template also supports a separately packaged handler.
The retired deployment role restricted to editing a fixed reader cannot perform this replacement. Use the approved production deployment identity. Do not expand the DEV roles.

## Gee Agent

The standalone gee-answer.json is input to the planner. Applying it directly would remove the router.
The live answer stack uses [a deletion guard](protect.json) for updates. See [CloudFormation stack policies](https://docs.aws.amazon.com/AWSCloudFormation/latest/UserGuide/protect-stack-resources.html).
The two slots share aggregate counters, with distinct readiness keys checked and checked-green. Only one version receives each request. Failed answer calls never replay.
Keep the scheduled probe disabled. Only the authorized fixed synthetic check may set readiness.

The [offline planner](Plan.java) and [slot checks](Slots.java) use JDK 21. The small shell launcher compiles them into a temporary directory. It reads local files and creates a new output directory for each plan. It never calls AWS. The [Java router](../ai/Router.java) shares the versioned gateway JAR and uses the separate RouterRole. Its permissions cover the two answer functions and their log group. The planner pins an exact object version for the router so reusing a slot cannot silently switch the active router.

1. Run `bash build.sh test` and `bash build.sh answer build` with a fresh output directory. Both commands test the packaged router and simulate staged releases and rollback. Compare `build/SHA256SUMS` and the generated catalogue. Use versioned encrypted object keys for the gateway and workers. Save the four exact parameters CodeKey, CodeVersion, WorkerKey and WorkerVersion as artifacts.json outside the repository.
2. Read the unmodified deployed answer template into live.json and the full website S3 PageKey object into live.html. Save the previous keys for rollback. Verify that production can answer before continuing. Only reuse the prior slot after the rollback window closes. An older browser can renew its catalogue after its slot is retired.
3. Generate each change set with the commands below, one phase at a time. Refresh live.json and live.html after each stack operation. Use the output template.json and parameters.json together. Check that live resources stay unchanged. Skip a no-op drain. Drain withdraws only the older mapping. Allow in-flight requests to finish for at least the gateway timeout before reusing it.

```sh
sh deploy/plan.sh drain live.json live.html drain-plan
sh deploy/plan.sh stage live.json live.html stage-plan --build build/gee-answer.json --artifacts artifacts.json
```

4. Verify the inactive functions’ hashes and worker revision against the build. Invoke the candidate logical ID printed by the planner using the private synthetic payload `{"check":"fictional"}`. Require verified and the correct model. Invoke a synthetic status and a public question with an evidence check against the candidate. Also test a fictional, consented everyday question and one follow-up. If verification fails, leave the current page and active route alone.
5. Enable both versions using the candidate’s verified revision. The plan uses the staged `RouterCandidate` metadata to pin the router to the verified gateway JAR and enables chat on that revision. Confirm a chat request reaches that revision through the router. The planner does not perform the model check. Confirm both versions return ready via POST /gee-answer on the apex and www hosts before switching the page.

```sh
sh deploy/plan.sh enable live.json live.html enable-plan --verified "$(cat build/version.txt)"
```

6. Publish the paired page using the website process above. Test an existing tab and a fresh tab, including a sourced answer and follow-up, on both domains. Keep both slots available. A rollback switches PageKey back to the previous immutable page while both revisions are still routed. Verify it before withdrawing a faulty mapping. PageKey is authoritative if a page switch fails after enabling a candidate. A later drain reconciles outputs with the served revision.

### First migration of an inline router

The planner can send requests directly to the live answer function only when its chat setting already matches the served revision. A direct route cannot enforce a disabled chat revision. If chat is disabled, keep the current router in place. Never enable chat just to pass the migration check.

1. Drain temporarily points API Gateway at the live answer function. For a live green slot the plan adds a scoped `GreenInvoke` permission. Check both domains and wait for in-flight requests to finish.
2. Stage replaces the disconnected inline handler with `Router::handleRequest` on `java21`. Confirm the new router’s hash, role and handler before enabling it.
3. Check the router’s literal S3 key and version against the staged gateway. For blue, compare the resolved stack parameters because the template contains references. For green, the planner also compares the literal gateway and router pins.
4. If staging fails, leave the verified direct route in place. After enabling, the next drain removes the temporary green permission. A repository merge alone leaves deployed AWS functions unchanged.
