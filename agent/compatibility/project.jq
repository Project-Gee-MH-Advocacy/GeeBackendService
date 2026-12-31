# Treat the older service as text. Unknown literal shapes require a review.
def require($ok; $label):
  if $ok then . else error("Compatibility mismatch in " + $label) end;

def section($left; $right):
  split($left)
  | require(length == 2; "start of private instruction")
  | .[1] | split($right)
  | require(length >= 2; "end of private instruction")
  | .[0];

def one_line($lines; $prefix; $expected):
  require([$lines[] | select(startswith($prefix))] == [$expected]; $prefix);

# This version of the service has a stricter relevance rule. Preserve it in full.
def service_audit:
  split("relevant means the answer addresses the question.")
  | require(length == 2; "audit anchor")
  | join("Reject changed actors, omitted exceptions, incomplete passages and changes from AND to OR. "
       + "relevant requires a direct answer to the question including its action and timing, not just the same subject.");

def check_instructions($rules; $dev):
  ($answer | split("\n") | map(sub("^ +"; ""))) as $lines
  | one_line($lines; "SYSTEM="; "SYSTEM=\"\"\"\($dev.generate.system)\"\"\"")
  | one_line($lines; "CHECK="; "CHECK=\"\"\"\($rules.audit.system | service_audit)\"\"\"")
  | one_line($lines; "rule=rule.replace("; "rule=rule.replace(\($rules.audit.form.match | @json), \($rules.audit.form.replacement | @json))")
  | require([$lines[] | select(startswith("citation="))] ==
      ["citation=\($rules.generate.citation.single | @json)", "citation='\($rules.generate.citation.multiple)'"]; "citation modes");

def check_questions($q):
  require($public[0].styles == $q.styles and $public[0].intents == $q.intents; "styles or intent order")
  | require($q.template == "{intent} {topics} in B.C.?"; "template")
  | one_line(($answer | split("\n") | map(sub("^ +"; ""))); "question=PUBLIC";
      "question=PUBLIC['intents'][i]+' '+'\($q.separator)'.join(t[0] for t in terms)+' in B.C.?'");

def focus_lines:
  to_entries | map("    '\(.key)':('\(.value.source)',\(.value.passage),'\(.value.hint)','\(.value.ask)'),");

def private_focus($rules):
  ($rules.focus | focus_lines) as $shared
  | ($stack | section("\nFOCUS={\n"; "\n}") | split("\n")) as $all
  | require(($all | map(split("'")[1]) | unique | length) == ($all | length); "duplicate topic")
  | require(($shared | length) == 13 and ($shared - $all) == []; "shared focus rules")
  | ($all - $shared) | require(length == 19; "private focus count") | sort;

check_instructions($version[0]; $preview[0])
| check_questions($question[0])
# Each path calls complete twice. Match whole assignment lines within the owning
# function so the nested procedure tone and the follow-up draft cannot collide.
| ($answer | section("\ndef grounded("; "\ndef generate(")) as $grounded
| ($answer | section("\ndef continue_chat("; "\ndef item(")) as $followup
| {
    focus: private_focus($version[0]),
    channel: ($stack | section("rules['public_channel']=("; "\nprobe=")),
    tone: ($grounded | section("\n    tone=("; "\n    draft=complete(profile,")),
    generation: ($grounded | section("\n    draft=complete(profile,"; "\n        dict(question=")),
    verification: ($grounded | section("\n    check=complete(profile,"; "\n        dict(question=")),
    followup_generation: ($followup | section("\n    instruction=("; "\n    material=packet.get(")),
    followup_verification: ($followup | section("\n    grading=("; "\n        dict(topic="))
  }
