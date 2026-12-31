import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Reproducible offline package for the media, speech and pipeline workers. */
final class WorkerBundle {
    private static final LinkOption NO_LINK = LinkOption.NOFOLLOW_LINKS;
    private static final LocalDateTime STAMP = LocalDateTime.of(2025, 1, 1, 0, 0);
    private static final HexFormat HEX = HexFormat.of();
    private record Member(Path source, String name, String hash) {}

    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Unsafe bundle entry or invalid fixture");
    }

    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException unavailable) { throw new AssertionError(unavailable); }
    }

    private static String copy(Path source, OutputStream out) throws IOException {
        require(Files.isRegularFile(source, NO_LINK));
        try (var input = new DigestInputStream(Files.newInputStream(source, NO_LINK), digest())) {
            input.transferTo(out);
            return HEX.formatHex(input.getMessageDigest().digest());
        }
    }

    private static List<Member> members(Path root, Path deps, Path manifest) throws IOException {
        var result = new ArrayList<Member>();
        try (var walk = Files.walk(deps)) {
            for (Path file : walk.sorted().toList()) {
                if (Files.isDirectory(file, NO_LINK)) continue;
                require(Files.isRegularFile(file, NO_LINK));
                var relative = deps.relativize(file);
                String name = relative.toString().replace(java.io.File.separatorChar, '/');
                require(!name.contains("\\") && !name.contains(":") && !name.startsWith("/")
                        && name.chars().noneMatch(c -> c < 32));
                if (name.endsWith(".pyc") || List.of(name.split("/")).contains("__pycache__")) continue;
                result.add(new Member(file, name, null));
            }
        }
        for (String name : List.of("mark.png", "media.py", "speech.py", "pipeline.py")) {
            result.add(new Member(root.resolve(name), name, null));
        }
        require(Files.isRegularFile(manifest, NO_LINK));
        byte[] data;
        try (var input = Files.newInputStream(manifest, NO_LINK)) { data = input.readAllBytes(); }
        result.add(new Member(manifest, "fixtures.json", HEX.formatHex(digest().digest(data))));
        Object parsed = Json.parse(StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(data)).toString());
        require(parsed instanceof Map<?, ?> entries && !entries.isEmpty());
        Path tests = root.getParent().getParent().resolve("tests");
        require(Files.isDirectory(tests, NO_LINK));
        for (var entry : ((Map<?, ?>) parsed).entrySet()) {
            require(entry.getKey() instanceof String hash && hash.matches("[0-9a-f]{64}"));
            require(entry.getValue() instanceof String sample && sample.matches("[a-zA-Z0-9][a-zA-Z0-9._-]*"));
            String name = (String) entry.getValue();
            Path parent = name.endsWith("pdf") ? tests : tests.resolve("fictional");
            require(Files.isDirectory(parent, NO_LINK));
            result.add(new Member(parent.resolve(name), "samples/" + name, (String) entry.getKey()));
        }
        require(result.size() < 65535 && result.stream().map(Member::name).distinct().count() == result.size());
        return result;
    }

    private static int unsignedShort(RandomAccessFile file) throws IOException {
        return Short.toUnsignedInt(Short.reverseBytes(file.readShort()));
    }

    // ZipOutputStream lacks a POSIX mode API. Set the ZIP32 central-directory host and
    // modes so bundled executables such as ffmpeg still run after Lambda extraction.
    private static void permissions(Path path, List<Member> members) throws IOException {
        try (var zip = new RandomAccessFile(path.toFile(), "rw")) {
            long end = zip.length() - 22; // Archive produced here has no comment.
            require(end > 0 && end < 0xffff_ffffL);
            zip.seek(end);
            require(zip.readInt() == 0x504b0506);
            zip.seek(end + 10);
            require(unsignedShort(zip) == members.size());
            zip.seek(end + 16);
            long pos = Integer.toUnsignedLong(Integer.reverseBytes(zip.readInt()));
            for (Member member : members) {
                zip.seek(pos);
                require(zip.readInt() == 0x504b0102);
                zip.seek(pos + 5);
                zip.writeByte(3); // Unix
                zip.seek(pos + 28);
                int name = unsignedShort(zip), extra = unsignedShort(zip), comment = unsignedShort(zip);
                zip.seek(pos + 40);
                zip.writeShort(Short.reverseBytes((short) (Files.isExecutable(member.source) ? 0100755 : 0100644)));
                pos += 46L + name + extra + comment;
            }
            require(pos == end);
        }
    }

    public static void main(String[] args) throws Exception {
        require(args.length == 3);
        Path root = Path.of(args[0]).toAbsolutePath();
        Path deps = Path.of(args[1]).toAbsolutePath();
        Path out = Path.of(args[2]).toAbsolutePath();
        require(Files.isDirectory(root, NO_LINK) && Files.isDirectory(deps, NO_LINK)
                && Files.isDirectory(out.getParent(), NO_LINK) && !Files.exists(out, NO_LINK));
        var files = members(root, deps, root.resolve("fixtures.json"));
        Path temp = Files.createTempFile(out.getParent(), ".gee-bundle-", ".tmp");
        try {
            try (var archive = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(temp)))) {
                archive.setLevel(5);
                for (Member member : files) {
                    var entry = new ZipEntry(member.name);
                    entry.setTimeLocal(STAMP);
                    archive.putNextEntry(entry);
                    String hash = copy(member.source, archive);
                    require(member.hash == null || hash.equals(member.hash));
                    archive.closeEntry();
                }
            }
            permissions(temp, files);
            String hash = copy(temp, OutputStream.nullOutputStream());
            Files.createLink(out, temp); // Atomic no-replace publication on the same filesystem.
            System.out.println("build/" + hash + ".zip");
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
