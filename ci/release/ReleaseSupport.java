import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.*;
import java.util.*;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Shared, bounded I/O for private release checks. Never return cloud diagnostics to a runner. */
class ReleaseSupport {
    static final int MIB = 1 << 20;
    static final String REPO = "Project-Gee-MH-Advocacy/GeePrivateBackend";
    static final String PAGE = "gee-com.html";
    static final List<String> FOUNDER_FILES = List.of("Project-G.svg", "style.css", "index.html");
    static final Map<String,String> MIME = Map.of(
            PAGE, "text/html", "index.html", "text/html", "Project-G.svg", "image/svg+xml", "style.css", "text/css");
    static final Map<String,Integer> LIMITS = Map.of(
            PAGE, 8*MIB, "index.html", 5*MIB, "style.css", MIB, "Project-G.svg", MIB/4);

    static final class Refused extends RuntimeException {
        private static final long serialVersionUID = 1L;
        Refused(String reason) { super(reason); }
    }
    static void require(boolean condition, String reason) {
        if (!condition) throw new Refused(reason);
    }
    static String text(byte[] bytes) {
        try { return UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString(); }
        catch (CharacterCodingException e) { throw new Refused("Invalid UTF-8."); }
    }
    static byte[] bytes(String s) { return s.getBytes(UTF_8); }
    static byte[] hash(byte[] bytes) {
        try { return MessageDigest.getInstance("SHA-256").digest(bytes); }
        catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }
    static String digest(byte[] bytes) { return HexFormat.of().formatHex(hash(bytes)); }
    static String pageKey(byte[] data) { return "gee-com/" + digest(data) + ".html"; }
    static boolean pageKeyValid(String key) { return key != null && key.matches("gee-com/[0-9a-f]{64}[.]html"); }
    static void checkSha(String sha) {
        require(sha != null && sha.matches("[0-9a-f]{40}"), "Expected a full reviewed GitHub SHA.");
    }
    static void checkDigest(String hash) {
        require(hash != null && hash.matches("sha256:[0-9a-f]{64}"), "Expected a SHA-256 digest.");
    }
    static int count(String text, String term) {
        int n = 0;
        for (int i = text.indexOf(term); i >= 0; i = text.indexOf(term, i + term.length())) n++;
        return n;
    }
    static Map<?,?> object(Object value) {
        if (value instanceof Map<?,?> map) return map;
        throw new Refused("Expected an object.");
    }
    static List<?> list(Object value) {
        if (value instanceof List<?> list) return list;
        throw new Refused("Expected a list.");
    }
    static String string(Object value) {
        if (value instanceof String s) return s;
        throw new Refused("Expected text.");
    }
    static long positive(Object value) {
        if (value instanceof Integer || value instanceof Long) {
            long n = ((Number)value).longValue();
            if (n > 0) return n;
        }
        throw new Refused("Expected a positive integer.");
    }
    static byte[] read(Path file, int limit) throws IOException {
        require(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS), "Missing release file or unsupported link.");
        long size = Files.size(file);
        require(size > 0 && size <= limit, "Invalid file size.");
        try (var stream = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            return read(stream,(int)size);
        }
    }
    static byte[] read(InputStream stream, int size) throws IOException {
        byte[] data = stream.readNBytes(size + 1);
        require(data.length == size, "Release file changed.");
        return data;
    }
    static void newFolder(Path target) {
        require(Files.notExists(target, LinkOption.NOFOLLOW_LINKS) && Files.isDirectory(target.toAbsolutePath().getParent()),
                "Use a new directory under a trusted existing parent.");
    }
    static void save(Path folder, Map<String,byte[]> files) throws IOException {
        newFolder(folder);
        Files.createDirectory(folder, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        var created = new ArrayList<Path>();
        try {
            for (var item : files.entrySet()) {
                Path output = folder.resolve(item.getKey());
                Files.createFile(output, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
                created.add(output);
                Files.write(output, item.getValue(), StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
            }
        } catch (Throwable failure) {
            for (Path file : created) Files.deleteIfExists(file);
            Files.deleteIfExists(folder);
            throw failure;
        }
    }
}
