# Test-only bridge for the two tracked catalogues. No runtime JSON library or copies in the JAR.
def literal:
  if type == "object" then
    "Map.ofEntries(" + (to_entries | map("Map.entry(\(.key|@json), \(.value|literal))") | join(", ")) + ")"
  elif type == "array" then "List.of(" + (map(literal) | join(", ")) + ")"
  elif type == "null" then error("Null fixture value")
  else @json end;

def checks($name):
  if type != "object" or length == 0 then error("Empty fixture catalogue") end
  | map("        RpcFormat.require(\"\($name)\", \(literal));") | join("\n");

"import com.projectgee.rpc.v1.RpcFormat;
import java.util.List;
import java.util.Map;
class Fixtures {
    public static void main(String[] args) {
\(.[0] | checks("output"))
\(.[1] | checks("evidence"))
        System.out.println(\"Validated \(.[0]|length) processor outputs and \(.[1]|length) evidence records\");
    }
}"
