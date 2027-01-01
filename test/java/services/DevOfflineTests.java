import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;

/** Shared assertions and isolated JVMs for tools that resolve paths relative to the working directory. */
abstract class DevOfflineTests extends Dev {
    interface Action { void run() throws Exception; }
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    static void eq(Object got,Object expected) {
        if (!Objects.equals(got,expected)) throw new AssertionError("Expected "+expected+", got "+got);
    }
    static void expect(Class<? extends Exception> type,Action action) {
        try { action.run(); }
        catch (Exception e) {
            if (type.isInstance(e)) return;
            throw new AssertionError("Expected "+type.getName(),e);
        }
        throw new AssertionError("Expected "+type.getName());
    }
    static void denied(Action action) { expect(SecurityException.class,action); }
    static void invalid(Action action) { expect(IllegalArgumentException.class,action); }

    static void isolated(Class<?> suite,String mode,boolean syntheticRoot) throws Exception {
        Path dir=Files.createTempDirectory("gee-offline-").toRealPath();
        try {
            Path root=syntheticRoot?dir.resolve("outputs/AWS/dev"):ROOT;
            if (syntheticRoot) {
                Path prompts=Files.createDirectories(root.resolve("prompts"));
                try (var sources=Files.list(ROOT.resolve("prompts"))) {
                    for (Path file:sources.toList()) Files.copy(file,prompts.resolve(file.getFileName()));
                }
            }
            String cp=Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
                    .map(entry->Path.of(entry).toAbsolutePath().toString()).collect(Collectors.joining(File.pathSeparator));
            var child=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),
                    "-ea","-Djava.awt.headless=true","-Djava.io.tmpdir="+dir,"-Dgee.dev="+root,
                    "-cp",cp,suite.getName(),mode,dir.toString()).directory(dir.toFile()).inheritIO();
            child.environment().keySet().retainAll(Set.of("PATH","LANG","JDK_JAVA_OPTIONS","JAVA_TOOL_OPTIONS"));
            child.environment().put("HOME",dir.toString());
            child.environment().put("TMPDIR",dir.toString());
            child.environment().put("GEE_CHAT_WORKSPACE",dir.toString());
            child.environment().put("GEE_CHAT_PINS",dir.resolve("pins.json").toString());
            child.environment().put("GEE_CHAT_VOICE_FIXTURES",dir.resolve("voice").toString());
            Process process=child.start();
            try {
                if (!process.waitFor(60,java.util.concurrent.TimeUnit.SECONDS))
                    throw new AssertionError("Timed out in "+suite.getName()+" "+mode);
                eq(process.exitValue(),0);
            } finally {
                if (process.isAlive()) process.destroyForcibly().waitFor();
            }
        } finally {
            try (var files=Files.walk(dir)) {
                for (Path path:files.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }
}
