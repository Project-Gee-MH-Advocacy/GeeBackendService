# Compile the closed shapes we use to Java predicates. Stop on a new keyword
# rather than silently accepting data that a schema would reject.
def require($ok): if $ok then . else error("Unsupported RPC schema") end;
def only($fields): require((keys - $fields) == []);
def basename: capture("^(?<name>[a-z]+)\\.schema\\.json$").name // error("Bad schema name");
# Local references form a finite graph. Reject cycles even if a test fixture
# never happens to traverse the bad branch.
def resolve($graph; $path):
  . as $key
  | require(($path | index($key)) == null and ($graph | has($key)))
  | all($graph[$key][]; resolve($graph; $path + [$key]));
def rules($names):
  if has("$ref") then
    only(["$ref"]) | .["$ref"] | basename | . as $name | require($names | index($name))
    | "link(\(@json))"
  elif has("oneOf") then
    only(["oneOf"]) | "oneOf(\(.oneOf | map(rules($names)) | join(", ")))"
  elif has("enum") then
    only(["enum"]) | require(.enum | length > 0 and all(.[]; type=="string"))
    | "strings(\(.enum|map(@json)|join(", ")))"
  elif has("const") then
    only(["const"]) | .const |
    if . == [] then "emptyList()"
    elif type == "number" then "number(\(.)L, \(.)L, true, false)"
    elif type == "string" or type == "boolean" then "constant(\(@json))"
    else error("Unsupported constant") end
  elif .type == "object" then
    only(["type","properties","additionalProperties","required"])
    | require(.additionalProperties == false and (.required|sort) == (.properties|keys))
    | "fields(Map.ofEntries(" + (.properties | to_entries |
       map("Map.entry(\(.key|@json), \(.value|rules($names)))") | join(", ")) + "))"
  elif .type == "array" then
    only(["type","items","minItems","maxItems","uniqueItems"])
    | "array(\(.items|rules($names)), \(.minItems), \(.maxItems), \(.uniqueItems // false))"
  elif .type == "string" then
    only(["type","minLength","maxLength","pattern"])
    | "text(\(.minLength // 0), \(.maxLength // 2147483647), \(.pattern|@json))"
  elif .type == "integer" or .type == "number" then
    only(["type","minimum","exclusiveMinimum","maximum"])
    | require(has("minimum") != has("exclusiveMinimum"))
    | "number(\(.minimum // .exclusiveMinimum)L, \(.maximum)L, \(.type=="integer"), \(has("exclusiveMinimum")))"
  elif .type == "boolean" then only(["type"]) | "Boolean.class::isInstance"
  else error("Unsupported rule") end;

map(require(.["$schema"] == "https://json-schema.org/draft/2020-12/schema")
    | (.["$id"] | ltrimstr("https://projectgee.com/rpc/v1/") | basename) as $key
    | {key:$key, value:del(.["$schema"],.["$id"])}) as $entries |
($entries | map(.key)) as $names |
($entries | map(.value = [.value | .. | objects | select(has("$ref")) | .["$ref"] | basename]) | from_entries) as $graph |
require(all($names[]; resolve($graph; []))) |
"package com.projectgee.rpc.v1;
import java.util.Map;
import java.util.function.Predicate;
import static com.projectgee.rpc.v1.Rules.*;
final class Catalogue {
    private Catalogue() {}
    static final Map<String, Predicate<Object>> TYPES = Map.ofEntries(
" + ($entries | map("        Map.entry(\(.key|@json), \(.value|rules($names)))") | join(",\n")) + "
    );
}"
