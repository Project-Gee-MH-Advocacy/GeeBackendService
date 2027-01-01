public final class AgentCompatibilityCheckShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("agent/compatibility/check.sh")) {
            f.copy("agent/sources.lock");
            f.write("agent/scripts/resolve.sh", """
                    set -eu
                    cp "$1" "$HOME/resolved"
                    catRoot="$2/GeeLargeLanguageModelPrompts"
                    mkdir -p "$catRoot/prompts/development/fixtures" "$catRoot/scripts"
                    echo reviewed > "$catRoot/prompts/development/fixtures/sample.md"
                    echo 'echo "$1" >> "$HOME/rendered"' > "$catRoot/scripts/catalogue.sh"
                    """);
            f.write("outputs/AWS/dev/prompts/sample.md", "different\n");
            f.contains(f.run(1), "sample.md");
            String pin = f.read("agent/sources.lock").lines()
                    .filter(s -> s.startsWith("GeeLargeLanguageModelPrompts ")).findFirst().orElseThrow();
            f.same(pin + "\n", f.read("../home/resolved"));
            f.same("ask-gee/question\nask-gee/v2\ndevelopment/answer-preview\n", f.read("../home/rendered"));
        }
    }
}
