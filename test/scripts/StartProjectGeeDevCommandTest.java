public final class StartProjectGeeDevCommandTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("Start-Project-Gee-Dev.command")) {
            f.write("node-stub", "node() { return 0; }\n");
            f.env.put("BASH_ENV", f.file("node-stub").toString());
            f.write("gee", """
                    printf '%s\\n' "$GEE_SOURCE" "$GEE_OPEN" "$#" "$*" > launched
                    """);
            f.write("outputs/server.mjs", "// local fixture");
            f.run(0);
            f.same(f.file("outputs") + "\n1\n0\n\n", f.read("launched"));
            f.env.put("GEE_PREVIEW_ONLY", "1");
            f.env.put("GEE_SOURCE", "must be unset");
            f.contains(f.run(0, "local", "--smoke"), "Contributor preview selected.");
            f.same("\n\n2\nlocal --smoke\n", f.read("launched"));
        }
    }
}
