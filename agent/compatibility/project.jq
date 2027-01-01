# Compare Markdown inputs and the gateway's assembly points without executing the gateway.
def require($ok; $label):
  if $ok then . else error("Compatibility mismatch in " + $label) end;

def doc($name):
  ($ARGS.named[$name + ".md"] // error("Missing " + $name)) | rtrimstr("\n");

def sections($name):
  doc($name) | split("## ")[1:] | map(split("\n\n") |
    {key: ($name + ".md#" + .[0]), value: (.[1:] | join("\n\n") | sub("\n+$"; ""))})
  | from_entries;

def resolve($name):
  sections($name) as $parts
  | walk(if type == "string" and startswith($name + ".md#")
         then ($parts[.] // error("Unknown reference " + .)) else . end);

def section($left; $right):
  $answer | split($left)
  | require(length == 2; "start of private instruction")
  | .[1] | split($right)
  | require(length >= 2; "end of private instruction")
  | .[0];

def check_instructions($rules; $dev):
  sections("answer-parts") as $parts
  | require(doc("answer") == $dev.generate.system; "generation")
  | require($parts["answer-parts.md#single"] == $rules.generate.citation.single; "single citation")
  | require($parts["answer-parts.md#multiple"] == $rules.generate.citation.multiple; "multiple citations")
  | require($parts["answer-parts.md#form-match"] == $rules.audit.form.match and
            $parts["answer-parts.md#form-replacement"] == $rules.audit.form.replacement; "form review")
  # Only the relevance rule is stricter in the gateway. The private digest covers its exact text.
  | ($rules.audit.system | split(" relevant ")) as $audit
  | require(($audit | length) == 2 and ($audit[1] | contains(" safe ")) and
            (doc("audit") | startswith($audit[0]) and endswith(" safe " + ($audit[1] | split(" safe ")[1]))); "audit")
  | require($stack | contains("rules.put(\"public_channel\", Prompts.text(\"channel\"));"); "channel")
  | require($answer | contains("rule.replace(Prompts.text(\"answer#form-match\"), Prompts.text(\"answer#form-replacement\"))")
      and contains("+ (procedure != null ? PROCEDURE_TONE : steps != null ? TONE : \"\") + GENERATION;")
      and contains("coverage == null ? VERIFICATION : VERIFICATION + PROCEDURE_VERIFICATION,")
      and contains("complete(profile, grading + FOLLOW_AUDIT,"); "assembly");

def check_questions($q):
  ($public[0] | resolve("public")) as $fields
  | require($fields.styles == $q.styles and $fields.intents == $q.intents; "styles or intent order")
  | require(doc("question") == $q.template; "template")
  | require($answer | contains("return Prompts.text(\"question\")")
      and contains("String.join(\($q.separator | @json), terms.stream()"); "question assembly");

def private_focus($rules):
  ($rules.focus | with_entries(.value |= [.source, .passage, .hint, .ask])) as $shared
  | ($focus | fromjson | resolve("focus"))
  | require(($focus | split("\n") | map(select(startswith("  \""))) | length) == length; "duplicate topic")
  | require(($shared | length) == 13 and (. + $shared == .); "shared focus rules")
  | delpaths($shared | keys | map([.]))
  | require(length == 19; "private focus count");

check_instructions($version[0]; $preview[0])
| check_questions($question[0])
| {
    focus: private_focus($version[0]),
    documents: ($ARGS.named | with_entries(select(.key | endswith(".md")))),
    imports: ($answer | split("\n") | map(select(contains("Prompts.")))),
    followup_draft: section("\n        String instruction = FOLLOW_PROMPT"; "\n        var selected = material."),
    followup_review: section("\n        String grading = explain"; "\n        if (!Boolean.TRUE.equals(reviewed.")
  }
