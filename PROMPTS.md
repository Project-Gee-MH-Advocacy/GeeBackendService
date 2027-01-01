# Gee prompts

Start with [Gee-Operating-Contract.md](outputs/Gee-Operating-Contract.md). Section 7 covers **Topics**.
The [gateway guide](outputs/AWS/gee-com/ai/README.md#editing-prompts) explains how Java loads the Markdown files.

[Backend](#backend) · [Shared prompts](#shared-prompts) · [Test prompts](#test-prompts)

## Backend

### Drafting and review

- [answer-parts.md](outputs/AWS/gee-com/ai/prompts/runtime/answer-parts.md)
- [answer.md](outputs/AWS/gee-com/ai/prompts/runtime/answer.md)
- [audit.md](outputs/AWS/gee-com/ai/prompts/runtime/audit.md)
- [channel.md](outputs/AWS/gee-com/ai/prompts/runtime/channel.md)
- [edits-parts.md](outputs/AWS/gee-com/ai/prompts/runtime/edits-parts.md)
- [fields-parts.md](outputs/AWS/gee-com/ai/prompts/runtime/fields-parts.md)
- [follow-parts.md](outputs/AWS/gee-com/ai/prompts/runtime/follow-parts.md)
- [follow-up.md](outputs/AWS/gee-com/ai/prompts/runtime/follow-up.md)
- [goals-parts.md](outputs/AWS/gee-com/ai/prompts/runtime/goals-parts.md)
- [grounded.md](outputs/AWS/gee-com/ai/prompts/runtime/grounded.md)
- [plain-language.md](outputs/AWS/gee-com/ai/prompts/runtime/plain-language.md)
- [probe-parts.md](outputs/AWS/gee-com/ai/prompts/runtime/probe-parts.md)
- [probe.md](outputs/AWS/gee-com/ai/prompts/runtime/probe.md)
- [question.md](outputs/AWS/gee-com/ai/prompts/runtime/question.md)
- [variants-parts.md](outputs/AWS/gee-com/ai/prompts/runtime/variants-parts.md)
- [verify-follow-up.md](outputs/AWS/gee-com/ai/prompts/runtime/verify-follow-up.md)
- [verify-grounded.md](outputs/AWS/gee-com/ai/prompts/runtime/verify-grounded.md)
- [welcome-parts.md](outputs/AWS/gee-com/ai/prompts/runtime/welcome-parts.md)

### Topics, evidence and examples

- [focus.md](outputs/AWS/gee-com/ai/prompts/catalogue/focus.md)
- [guide.md](outputs/AWS/gee-com/ai/prompts/catalogue/guide.md)
- [provisions.md](outputs/AWS/gee-com/ai/prompts/catalogue/provisions.md)
- [public.md](outputs/AWS/gee-com/ai/prompts/catalogue/public.md)
- [reader-topics.md](outputs/AWS/gee-com/ai/prompts/catalogue/reader-topics.md)
- [synthetic126.md](outputs/AWS/gee-com/ai/prompts/catalogue/synthetic126.md)

### Development examples

- [library-book.md](outputs/AWS/dev/prompts/library-book.md)
- [library-map.md](outputs/AWS/dev/prompts/library-map.md)
- [library-quiet.md](outputs/AWS/dev/prompts/library-quiet.md)
- [library.md](outputs/AWS/dev/prompts/library.md)
- [probe.md](outputs/AWS/dev/prompts/probe.md)
- [selection-advisor.md](outputs/AWS/dev/prompts/selection-advisor.md)
- [selection-form.md](outputs/AWS/dev/prompts/selection-form.md)
- [selection-hearing.md](outputs/AWS/dev/prompts/selection-hearing.md)
- [selection-notice.md](outputs/AWS/dev/prompts/selection-notice.md)
- [selection-panel.md](outputs/AWS/dev/prompts/selection-panel.md)
- [selection-rights.md](outputs/AWS/dev/prompts/selection-rights.md)
- [selection.md](outputs/AWS/dev/prompts/selection.md)

### Contract tests

- [adventure.md](outputs/tests/gee_contract/prompts/adventure.md)
- [calm.md](outputs/tests/gee_contract/prompts/calm.md)
- [chat-turn.md](outputs/tests/gee_contract/prompts/chat-turn.md)
- [company.md](outputs/tests/gee_contract/prompts/company.md)
- [joke.md](outputs/tests/gee_contract/prompts/joke.md)
- [poem.md](outputs/tests/gee_contract/prompts/poem.md)

## Shared prompts

These links use the GeeLargeLanguageModelPrompts revision in [sources.lock](agent/sources.lock).

### Question templates

- [intents.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/ask-gee/question/intents.md)
- [style-next.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/ask-gee/question/style-next.md)
- [style-plain.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/ask-gee/question/style-plain.md)
- [style-words.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/ask-gee/question/style-words.md)
- [style-written.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/ask-gee/question/style-written.md)
- [template.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/ask-gee/question/template.md)

### Ask Gee v2

- [answer.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/ask-gee/v2/answer.md)
- [audit-form.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/ask-gee/v2/audit-form.md)
- [audit.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/ask-gee/v2/audit.md)
- [cite-multiple.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/ask-gee/v2/cite-multiple.md)
- [cite-single.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/ask-gee/v2/cite-single.md)
- [focus-complaints.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/ask-gee/v2/focus-complaints.md)
- [focus-corrections.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/ask-gee/v2/focus-corrections.md)
- [focus-hearing.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/ask-gee/v2/focus-hearing.md)
- [focus-interpreter.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/ask-gee/v2/focus-interpreter.md)
- [focus-leave.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/ask-gee/v2/focus-leave.md)
- [focus-records.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/ask-gee/v2/focus-records.md)
- [focus-representation.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/ask-gee/v2/focus-representation.md)
- [focus-request-on-behalf.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/ask-gee/v2/focus-request-on-behalf.md)
- [focus-rights-advice-signature.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/ask-gee/v2/focus-rights-advice-signature.md)
- [focus-rights-advice.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/ask-gee/v2/focus-rights-advice.md)
- [focus-second-opinion.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/ask-gee/v2/focus-second-opinion.md)
- [focus-transfer.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/ask-gee/v2/focus-transfer.md)
- [focus-treatment-change.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/ask-gee/v2/focus-treatment-change.md)

### Ask Gee v1

- [answer.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/ask-gee/v1/answer.md)
- [audit.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/ask-gee/v1/audit.md)

### Answer preview

- [answer.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/development/answer-preview/answer.md)

### Shared development examples

- [library-book.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/development/fixtures/library-book.md)
- [library-map.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/development/fixtures/library-map.md)
- [library-quiet.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/development/fixtures/library-quiet.md)
- [library.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/development/fixtures/library.md)
- [probe.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/development/fixtures/probe.md)
- [selection-advisor.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/development/fixtures/selection-advisor.md)
- [selection-form.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/development/fixtures/selection-form.md)
- [selection-hearing.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/development/fixtures/selection-hearing.md)
- [selection-notice.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/development/fixtures/selection-notice.md)
- [selection-panel.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/development/fixtures/selection-panel.md)
- [selection-rights.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/development/fixtures/selection-rights.md)
- [selection.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/development/fixtures/selection.md)

### Contributor instructions

- [package-engineer.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/package-engineer.md)
- [package-reviewer.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/prompts/package-reviewer.md)

Sample work order · [frontend-source-search.md](https://github.com/Project-Gee-MH-Advocacy/GeeLargeLanguageModelPrompts/blob/4659d56bd3940692f158e5115e36db2a45209a57/work-orders/frontend-source-search.md)

## Test prompts

These links point to the Markdown fixtures in GeeTestingPlatform.

### Conversation tests

- [adventure.md](https://github.com/Project-Gee-MH-Advocacy/GeeTestingPlatform/blob/f1b1e7bfaed0dd615dc2f842932c4a1713496cb5/tests/prompts/adventure.md)
- [calm.md](https://github.com/Project-Gee-MH-Advocacy/GeeTestingPlatform/blob/f1b1e7bfaed0dd615dc2f842932c4a1713496cb5/tests/prompts/calm.md)
- [chat-turn.md](https://github.com/Project-Gee-MH-Advocacy/GeeTestingPlatform/blob/f1b1e7bfaed0dd615dc2f842932c4a1713496cb5/tests/prompts/chat-turn.md)
- [company.md](https://github.com/Project-Gee-MH-Advocacy/GeeTestingPlatform/blob/f1b1e7bfaed0dd615dc2f842932c4a1713496cb5/tests/prompts/company.md)
- [joke.md](https://github.com/Project-Gee-MH-Advocacy/GeeTestingPlatform/blob/f1b1e7bfaed0dd615dc2f842932c4a1713496cb5/tests/prompts/joke.md)
- [poem.md](https://github.com/Project-Gee-MH-Advocacy/GeeTestingPlatform/blob/f1b1e7bfaed0dd615dc2f842932c4a1713496cb5/tests/prompts/poem.md)

### Service tests

- [activation.md](https://github.com/Project-Gee-MH-Advocacy/GeeTestingPlatform/blob/f1b1e7bfaed0dd615dc2f842932c4a1713496cb5/services/doubles/prompts/activation.md)
