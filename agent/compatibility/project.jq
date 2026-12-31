# Treat the Java service as text. Unknown literal shapes require review.
($answer | split("\n") | map(sub("^ +"; ""))) as $lines
|
def require($ok; $label):
  if $ok then . else error("Compatibility mismatch in " + $label) end;

def literal($name):
  "private static final String \($name) = " as $prefix
  | [$lines[] | select(startswith($prefix))]
  | require(length == 1 and (.[0] | endswith(";")); $name)
  | .[0] | ltrimstr($prefix) | rtrimstr(";") | fromjson;

def channel:
  $stack | split("private static final String CHANNEL =\n")
  | require(length == 2; "public channel")
  | .[1] | split(";\n")[0] | split("\n")
  | map(sub("^ +([+] )?"; "") | fromjson) | join("");

def line($expected):
  require([$lines[] | select(. == $expected)] | length == 1; $expected);

def section($left; $right):
  $answer | split($left)
  | require(length == 2; "start of private instruction")
  | .[1] | split($right)
  | require(length >= 2; "end of private instruction")
  | .[0];

# The answer gateway uses a stricter relevance rule than the generic catalogue.
def service_audit:
  split("relevant means the answer addresses the question.")
  | require(length == 2; "audit anchor")
  | join("Reject changed actors, omitted exceptions, incomplete passages and changes from AND to OR. "
       + "relevant requires a direct answer to the question including its action and timing, not just the same subject.");

def check_instructions($rules; $dev):
  require(literal("SYSTEM") == $dev.generate.system; "generation")
  | require(literal("CHECK") == ($rules.audit.system | service_audit); "audit")
  | require(literal("SINGLE") == $rules.generate.citation.single; "single citation")
  | require(literal("MULTIPLE") == $rules.generate.citation.multiple; "multiple citations")
  | line("rule = rule.replace(\($rules.audit.form.match | @json), \($rules.audit.form.replacement | @json));")
  | line("+ (procedure != null ? PROCEDURE_TONE : steps != null ? TONE : \"\") + GENERATION;")
  | line("var check = complete(profile, coverage == null ? VERIFICATION : VERIFICATION + PROCEDURE_VERIFICATION,")
  | line("var reviewed = complete(profile, grading + FOLLOW_AUDIT,");

def check_questions($q):
  require($public[0].styles == $q.styles and $public[0].intents == $q.intents; "styles or intent order")
  | require($q.template == "{intent} {topics} in B.C.?"; "template")
  | line("String question = list(config.get(\"intents\")).get(intent) + \" \"")
  | line("+ String.join(\($q.separator | @json), terms.stream().map(term -> (String) term.getFirst()).toList()) + \" in B.C.?\";");

def private_focus($rules):
  ($rules.focus | with_entries(.value |= [.source, .passage, .hint, .ask])) as $shared
  | ($focus | fromjson)
  | require(($focus | split("\n") | map(select(startswith("  \""))) | length) == length; "duplicate topic")
  | require(($shared | length) == 13 and (. + $shared == .); "shared focus rules")
  | delpaths($shared | keys | map([.]))
  | require(length == 19; "private focus count");

check_instructions($version[0]; $preview[0])
| check_questions($question[0])
| {
    focus: private_focus($version[0]),
    channel: channel,
    tone: literal("TONE"),
    generation: literal("GENERATION"),
    verification: literal("VERIFICATION"),
    procedure_tone: literal("PROCEDURE_TONE"),
    procedure_verification: literal("PROCEDURE_VERIFICATION"),
    followup_generation: [literal("FOLLOW_PROMPT"), literal("FOLLOW_EXPLAIN"), literal("FOLLOW_GENERAL"),
                          literal("FOLLOW_SCRIPT"), literal("FOLLOW_SUGGEST")],
    followup_verification: literal("FOLLOW_AUDIT"),
    followup_draft: section("\n        String instruction = FOLLOW_PROMPT"; "\n        var selected = material."),
    followup_review: section("\n        String grading = explain"; "\n        if (!Boolean.TRUE.equals(reviewed.")
  }
