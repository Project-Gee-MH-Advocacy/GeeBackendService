import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Only the exact manifest may be read. Never extract a path supplied by an archive. */
final class ReleaseArchive extends ReleaseSupport {
    private static void check(boolean valid) {
        require(valid, "Invalid release ZIP, file types, manifest or limits.");
    }
    private static int u16(ByteBuffer b, int offset) { return Short.toUnsignedInt(b.getShort(offset)); }
    private static int u32(ByteBuffer b, int offset) { return Math.toIntExact(Integer.toUnsignedLong(b.getInt(offset))); }

    // ZipFile does not expose the Unix type or DOS directory flag. Inspect the central
    // directory, including the ZIP64 end records used by GitHub, before opening entries.
    private static void central(byte[] zip, int expected) {
        var b = ByteBuffer.wrap(zip).order(ByteOrder.LITTLE_ENDIAN);
        int end = zip.length - 22;
        while (end >= 0 && end >= zip.length - 65557 && b.getInt(end) != 0x06054b50) end--;
        check(end >= 0 && zip.length - end == 22 + u16(b, end + 20) && b.getInt(end + 4) == 0);
        int directory, size, stop;
        if (end >= 20 && b.getInt(end - 20) == 0x07064b50) {
            check(b.getInt(end - 16) == 0 && b.getInt(end - 4) == 1);
            stop = Math.toIntExact(b.getLong(end - 12));
            check(b.getInt(stop) == 0x06064b50 && b.getLong(stop + 16) == 0 &&
                    b.getLong(stop + 24) == expected && b.getLong(stop + 32) == expected);
            size = Math.toIntExact(b.getLong(stop + 40));
            directory = Math.toIntExact(b.getLong(stop + 48));
        } else {
            check(u16(b, end + 8) == expected && u16(b, end + 10) == expected);
            stop = end;
            size = u32(b, end + 12);
            directory = u32(b, end + 16);
        }
        check(directory > 0 && size > 0 && (long)directory + size == stop);
        int pos = directory;
        for (int i = 0; i < expected; i++) {
            check(b.getInt(pos) == 0x02014b50 && (u16(b, pos + 8) & 1) == 0);
            int mode = u16(b, pos + 40) & 0170000;
            check((mode == 0 || mode == 0100000) && (u16(b, pos + 38) & 0x10) == 0);
            int name = u16(b, pos + 28), extra = u16(b, pos + 30), comment = u16(b, pos + 32);
            int local = u32(b, pos + 42);
            check(local < directory && b.getInt(local) == 0x04034b50 && u16(b, local + 26) == name
                    && u16(b, local + 6) == u16(b, pos + 8) && u16(b, local + 8) == u16(b, pos + 10)
                    && Arrays.equals(zip, pos+46, pos+46+name, zip, local+30, local+30+name));
            pos += 46 + name + extra + comment;
        }
        check(pos == stop);
    }

    static Map<String,byte[]> unpack(byte[] zip, Map<String,Integer> limits, int budget) throws IOException {
        central(zip, limits.size());
        Path tmp = Files.createTempFile("gee-release-", ".zip");
        try {
            Files.write(tmp, zip, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
            try (var archive = new ZipFile(tmp.toFile())) {
                return unpack(archive,limits,budget);
            }
        } finally { Files.deleteIfExists(tmp); }
    }

    static Map<String,byte[]> unpack(ZipFile archive, Map<String,Integer> limits, int budget) throws IOException {
        var result = new TreeMap<String,byte[]>();
        check(archive.size() == limits.size());
        var entries = archive.entries();
        while (entries.hasMoreElements()) {
            var member = entries.nextElement();
            String name = member.getName();
            long size = member.getSize();
            check(!result.containsKey(name) && size > 0 && size <= limits.getOrDefault(name,0)
                    && size <= budget && (member.getMethod() == ZipEntry.STORED || member.getMethod() == ZipEntry.DEFLATED));
            try (var input = archive.getInputStream(member)) {
                byte[] data = input.readNBytes((int)size + 1);
                var crc = new CRC32();
                crc.update(data);
                check(data.length == size && member.getCrc() == crc.getValue());
                result.put(name, data);
                budget -= data.length;
            }
        }
        check(result.keySet().equals(limits.keySet()));
        return result;
    }
}
