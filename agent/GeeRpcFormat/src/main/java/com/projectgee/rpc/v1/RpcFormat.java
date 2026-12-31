package com.projectgee.rpc.v1;

import java.math.BigDecimal;
import java.net.URI;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static com.projectgee.rpc.v1.Rules.decimal;

/** Checks decoded JSON without I/O, logging, or returning input in a diagnostic. */
public final class RpcFormat {
    public static final int VERSION = 1;
    private static final DateTimeFormatter UPDATED = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss 'UTC'")
            .withResolverStyle(ResolverStyle.STRICT);

    private RpcFormat() {}

    public static Set<String> types() {
        return Catalogue.TYPES.keySet();
    }

    /** The caller selects the schema. Never let a payload choose a weaker schema. */
    public static boolean valid(String type, Object value) {
        if (type == null || !(value instanceof Map<?, ?> map)) return false;
        var rule = Catalogue.TYPES.get(type);
        if (rule == null || !rule.test(map)) return false;
        try {
            return switch (type) {
                case "asset" -> dates(map);
                case "text" -> pages(map);
                case "audio", "video" -> timeline(map);
                case "turn" -> decimal(map.get("end")).compareTo(decimal(map.get("start"))) >= 0;
                case "reference", "provider" -> evidence(map);
                case "draft" -> length(list(map, "segments")) <= 580;
                case "generation" -> passages(list(map, "sources"), null);
                case "review" -> passages(list(map, "originals"), (Map<?, ?>) map.get("candidate"));
                case "audit" -> distinctClaims(list(map, "rows"));
                default -> true;
            };
        } catch (DateTimeException | IllegalArgumentException invalid) {
            return false;
        }
    }

    public static void require(String type, Object value) {
        if (!valid(type, value)) throw new IllegalArgumentException("Invalid RPC v1 data");
    }

    private static List<?> list(Map<?, ?> map, String key) {
        return (List<?>) map.get(key);
    }

    private static boolean dates(Map<?, ?> asset) {
        LocalDate created = LocalDate.parse((String) asset.get("created"));
        String event = (String) asset.get("event");
        if (!event.isEmpty()) LocalDate.parse(event);
        return !LocalDateTime.parse((String) asset.get("updated"), UPDATED).toLocalDate().isBefore(created);
    }

    private static boolean pages(Map<?, ?> output) {
        int count = ((Number) output.get("pageCount")).intValue();
        List<?> ids = list(output, "pageUIDs");
        List<?> pages = list(output, "pages");
        if (pages.size() != count || (!ids.isEmpty() && ids.size() != count)) return false;
        return Boolean.TRUE.equals(output.get("needsOCR")) || pages.stream().noneMatch(p -> ((String) p).isBlank());
    }

    private static boolean timeline(Map<?, ?> output) {
        BigDecimal duration = decimal(output.get("duration"));
        List<?> offsets = list(output, "references");
        if (offsets.size() != duration.intValue() / 30 + 1) return false;
        int expected = 0;
        for (Object offset : offsets) {
            if (((Number) offset).intValue() != expected) return false;
            expected += 30;
        }
        BigDecimal previous = BigDecimal.ZERO;
        for (Object item : list(output, "turns")) {
            Map<?, ?> turn = (Map<?, ?>) item;
            BigDecimal start = decimal(turn.get("start"));
            if (start.compareTo(previous) < 0 || decimal(turn.get("end")).compareTo(duration) > 0) return false;
            previous = start;
        }
        return true;
    }

    private static boolean evidence(Map<?, ?> source) {
        String edition = (String) source.get("edition");
        if (!"Unknown".equals(edition)) LocalDate.parse(edition);
        if (source.get("provider") instanceof Map<?, ?> provider) {
            LocalDate.parse((String) provider.get("checked"));
        }
        URI uri = URI.create((String) source.get("url"));
        return uri.getHost() != null && uri.getRawUserInfo() == null;
    }

    private static int length(List<?> segments) {
        int size = segments.size() - 1;
        for (Object part : segments) size += ((String) part).length();
        return size;
    }

    private static boolean passages(List<?> originals, Map<?, ?> candidate) {
        Set<Object> editions = new HashSet<>();
        Set<String> ids = new HashSet<>();
        Set<String> sources = new HashSet<>();
        for (Object item : originals) {
            Map<?, ?> passage = (Map<?, ?>) item;
            editions.add(passage.get("edition"));
            String id = (String) passage.get("id");
            if (!ids.add(id)) return false;
            sources.add(id.substring(0, id.indexOf(':')));
        }
        return editions.size() == 1 && sources.size() <= 7
                && (candidate == null || sources.equals(new HashSet<>(list(candidate, "citations"))));
    }

    // JSON numbers with different Java representations can still denote the same segment.
    private static boolean distinctClaims(List<?> rows) {
        Set<List<?>> seen = new HashSet<>();
        for (Object item : rows) {
            Map<?, ?> row = (Map<?, ?>) item;
            if (!seen.add(List.of(((Number) row.get("segment")).intValue(),
                    row.get("verdict"), row.get("passageId")))) return false;
        }
        return true;
    }
}
