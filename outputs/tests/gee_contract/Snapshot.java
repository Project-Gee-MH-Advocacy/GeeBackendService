import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Pattern;

/** Export only synthetic adapters. Never execute source files or include the reference library. */
final class Snapshot {
    private static final Pattern PRIVATE = Pattern.compile(
        "@(?!:|example\\.invalid\\b(?!\\.))|/Users/|[A-F0-9]{8} · SEQ|<template|data:image|https?://(?!example\\.invalid/)"
        + "|\\b\\d{3}[-. ]\\d{3}[-. ]\\d{4}\\b|\\d{10,}|6BEB2BE4|__GEE_INFO__|BEGIN .* KEY");
    private static final String DIRECTORY = """
         const colleges=Object.fromEntries(['physicianComplaint','nurseComplaint'].map(key=>[key,{
          title:key,label:'Fictional '+key,intro:'Synthetic directory',steps:['Read the fictional form.'],
          help:'Synthetic help',url:'https://example.invalid/'+key
         }]))
        """;
    private static final String REFERENCES = """
         const refs=Object.fromEntries(
         ['notice','advisor','hearing','form','board','glossary','physicianComplaint','nurseComplaint'].map(k=>[k,[k,'https://example.invalid/'+k,'00000000','Synthetic reference']]))
        """;

    private static String digest(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new AssertionError(unavailable);
        }
    }

    private static void require(boolean ok) {
        if (!ok) throw new IllegalArgumentException("Unexpected source structure or non-fixture content. Review locally.");
    }

    static String sanitize(String page) {
        int from = page.indexOf("function mountGeeChat(");
        int end = page.indexOf("</script>", from);
        require(from >= 0 && end > from);
        String js = page.substring(from, end);
        js = Pattern.compile("(?s)<svg .*?</svg>").matcher(js).replaceAll(match ->
            match.group().contains("class=\"gc-mark\"") ? "<svg class=\"gc-mark\"></svg>" : "<svg></svg>");
        js = js.replaceAll("(?U)const address='[\\w.+-]+@[\\w.-]+\\.[a-z]+'", "const address='hello@example.invalid'");
        int colleges = js.indexOf(" const colleges=");
        if (colleges >= 0) {
            int sections = js.indexOf(" function collegeSections(", colleges);
            require(sections > colleges);
            String directory = js.substring(colleges, sections);
            require(directory.contains("physicianComplaint:") && directory.contains("nurseComplaint:"));
            js = js.substring(0, colleges) + DIRECTORY + js.substring(sections);
        }
        int act = js.indexOf(" const act=");
        int home = js.indexOf(" const home=", act);
        require(act >= 0 && home > act);
        js = js.substring(0, act) + REFERENCES + js.substring(home);
        js = js.replaceAll("const kind=\\{(?:\"[A-F0-9]{8}\": \"[^\"]+\"(?:, )?)+\\}\\[id\\]", "const kind='Synthetic source'");
        require(!PRIVATE.matcher(js).find());
        return js;
    }

    static String fixture(String mac, String preset, Map<?,?> rules) {
        require(!rules.isEmpty());
        new Guards(rules); // Compile every privacy rule before accepting a refresh.
        var object = new StringJoiner(",\n    ", "{\n    ", "\n  }");
        for (var entry : rules.entrySet()) {
            require(entry.getKey() instanceof String && entry.getValue() instanceof String);
            object.add(Json.stringify(entry.getKey()) + ": " + Json.stringify(entry.getValue()));
        }
        return "{\n  \"mac\": " + Json.stringify(mac) + ",\n  \"preset\": " + Json.stringify(preset)
            + ",\n  \"rules\": " + object + "\n}\n";
    }

    // Legacy Mac checkouts have separate source. Check its four reviewed functions as text only.
    // A policy change needs a corresponding Java guard update before refreshing any fixture.
    static void verifyGuards(Path local, Path here) throws IOException {
        if (Files.isRegularFile(local.resolve("Guards.java"))) {
            require(Files.mismatch(local.resolve("Guards.java"), here.resolve("Guards.java")) == -1);
            return;
        }
        String source = Files.readString(local.resolve("preview.py")).replace("\r\n", "\n");
        var methods = Pattern.compile("(?m)^def (?:allowed|signature|signed|chat)\\([^\\n]*\\):[^\\n]*(?:\\n(?:[ \\t][^\\n]*|(?=\\n)))*")
            .matcher(source).results().map(match -> match.group().stripTrailing()).toList();
        require(methods.size() == 4);
        require(digest(String.join("\n\n", methods) + "\n")
            .equals("2976fafec39603a37fabc75851d984452f733832ab2be5924ad90709ef4b1f8c"));
    }

    public static void main(String[] args) throws IOException {
        boolean write = args.length == 1 && args[0].equals("--write");
        if (!write && args.length != 0) throw new IllegalArgumentException("Usage: snapshot [--write]");
        Path here = Path.of(System.getProperty("gee.tests"));
        Path workspace = here.resolve("../../../..").normalize();
        Path local = workspace.resolve("be/outputs/Local");
        verifyGuards(local, here);
        String mac = sanitize(Files.readString(local.resolve("Gee.html")));
        String preset = sanitize(Files.readString(workspace.resolve("che/outputs/Gee-Chat.html")));
        var rules = (Map<?, ?>) Json.parse(Files.readString(local.resolve("chat-rules.json")));
        String data = fixture(mac, preset, rules);
        Path out = here.resolve("fixture.json");
        if (write) {
            Path temp = Files.createTempFile(here, ".fixture-", ".json");
            try {
                Files.writeString(temp, data);
                Files.move(temp, out, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temp);
            }
        } else if (!data.equals(Files.readString(out))) {
            throw new IllegalStateException("Stale Gee guard fixture. Refresh, inspect and rerun before CD.");
        }
        System.out.println("Synthetic guard fixture " + digest(data).substring(0, 12));
    }
}
