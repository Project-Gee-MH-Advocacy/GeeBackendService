public final class AgentScriptsPromptsShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("agent/scripts/prompts.sh")) {
            f.write("catalogue/scripts/verify.sh", "echo verified\n");
            f.write("catalogue/scripts/render.sh", "echo \"$1/$2\"\n");
            f.write("catalogue/scripts/catalogue.sh", """
                    [[ "$1" == ask-gee/question ]] || exit 23
                    echo '{"template":"question","separator":" / ","intents":["one","two"],
                      "styles":{"plain":"A","next":"B","written":"C","words":"D"}}'
                    """);
            f.write("baseline", "v2/audit-form\n");
            f.write("agent/prompts.sha256", f.sha256("baseline") + "  audit-form.md\n");
            f.contains(f.run(0, "catalogue", "new prompts"), "audit-form.md: OK");
            f.same("v2/multiple\n", f.read("new prompts/multiple.md"));
            f.same("question", f.read("new prompts/question.md"));
            f.same(" / ", f.read("new prompts/separator.md"));
            f.same("one\ntwo\n", f.read("new prompts/intents.md"));
            f.same("C", f.read("new prompts/written.md"));
            f.absent("new prompts/question.json");
            f.write("catalogue/scripts/render.sh", "echo changed\n");
            f.contains(f.run(1, "catalogue", "unreviewed"), "audit-form.md: FAILED");
        }
    }
}
