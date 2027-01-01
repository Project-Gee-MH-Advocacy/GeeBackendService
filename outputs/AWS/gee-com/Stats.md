# Our Stats

The eighth navigation link opens `/rights/how-it-works?view=stats`. It uses the existing public page and the existing visitor counter. It does not require a new server route, analytics service or admin access. Keep the default How Gee works page and its active link separate. The local build also produces `Our-Stats.html`.

## What the numbers cover

The figures in `stats.json` come from controlled tests on 31 December 2026. They describe the specific runs below. Never use them as a measure of live accuracy or reader satisfaction.

- **Harder questions.** Compare two runs of the same 100 harder questions on 31 December 2026. The 17:01 UTC retest (build c94e4275ba740091) showed 100 answers. All 100 passed separate review for directness and support, including cases 60 and 76. The chart by topic covers the 16:50 UTC run. The topic counts were aggregated from the Before and After columns of the same dated snapshot of Gee-hard-100-comparison.csv (SHA-256 d6dbe71d2024cb7ba58e7df81c400c128ed5aea02de7fd66cd314591e3fe2193). The initial hard run included ten service outages. Case 60 had an incorrect reply and case 76 was withheld in the featured retest. Use complete runs and a separate AI review of directness and support. Keep the timing, examples and totals together. Subsequent tests may differ.
- **Answer review.** The direct-answer review (`Gee-direct-answers.csv` and the run summaries) used the same 100 fictional questions for the baseline and builds 289, 305, 311 and 316. The headline counts a question only if the displayed answer addressed it fully and stayed within the cited evidence. An unanswered question stays in the denominator. The gap numbers are one-based positions in the test set. Baseline checks covered groups of claims. Later checks covered sentences. An automatic pass can still fail the separate review.
- **Speed.** The comparison and raw timings in `Gee-AWS-comparison.csv` and `Gee-AWS-load-test.csv` cover three one-minute runs, each with six concurrent simulated chats. Histogram bins start at 0, 1, 1.5, 2 and 2.5 seconds, inclusive. Overall percentiles use nearest rank. The cited-answer median uses the middle pair for an even sample. Response time, browser time to confirmation and the two-second preparation flag measure different intervals.
- **Feedback.** The isolated LiveValidation button test documented in `Gateway.md` supplied four Correct and two Wrong ratings and one submission in each of the four report categories. These counts are independent of the review and speed runs.
- **Public data.** The build counts catalogue entries, unique populated source IDs and distinct URLs. Entry page loads follow the same combined counter as the footer. A reload may count again. The visible tab checks the total every five seconds. The time shown is the last successful read on this device, even if the total stayed the same. A failed read hides the number until a valid, nondecreasing total arrives. Viewing Our Stats and checking the total do not add visits.

## Updating the page

Keep the aggregate test data, explanations, units, dates and review example together. Update the fixed chart sizes and assertions if the test design changes. The 35 data-measure attributes correspond to the published chat metric names in the regional stack. Do not put conversation text, individual reports, credentials or private dashboard links into public assets.

Build from the repository root with `bash outputs/AWS/gee-com/build.sh patient gee-com.html`, run `bash outputs/tests/services.sh site` and use the existing browser checks in `check.cjs` to verify navigation, chart selection, enlarged text and mobile layout.
