package com.projectgee.rpc.v1;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/** Primitives used by the generated catalogue. Input is already decoded JSON. */
final class Rules {
    private Rules() {}

    static Predicate<Object> fields(Map<String, Predicate<Object>> shape) {
        return value -> {
            if (!(value instanceof Map<?, ?> map) || map.size() != shape.size()) return false;
            for (var entry : shape.entrySet()) {
                if (!entry.getValue().test(map.get(entry.getKey()))) return false;
            }
            return true;
        };
    }

    static Predicate<Object> link(String name) {
        return value -> RpcFormat.valid(name, value);
    }

    @SafeVarargs
    static Predicate<Object> oneOf(Predicate<Object>... options) {
        return value -> {
            boolean found = false;
            for (var option : options) {
                if (!option.test(value)) continue;
                if (found) return false;
                found = true;
            }
            return found;
        };
    }

    static Predicate<Object> strings(String... options) {
        Set<String> allowed = Set.of(options);
        return value -> value instanceof String s && allowed.contains(s);
    }

    static Predicate<Object> constant(Object expected) {
        return expected::equals;
    }

    static Predicate<Object> emptyList() {
        return value -> value instanceof List<?> list && list.isEmpty();
    }

    static Predicate<Object> text(int min, int max, String pattern) {
        Pattern regex = pattern == null ? null : Pattern.compile(pattern, Pattern.UNICODE_CHARACTER_CLASS);
        return value -> {
            if (!(value instanceof String s) || s.length() > 2L * max) return false;
            int length = s.codePointCount(0, s.length());
            return length >= min && length <= max && (regex == null || regex.matcher(s).find());
        };
    }

    static BigDecimal decimal(Object value) {
        return switch (value) {
            case BigDecimal d -> d;
            case BigInteger i -> new BigDecimal(i);
            case Byte b -> BigDecimal.valueOf(b);
            case Short s -> BigDecimal.valueOf(s);
            case Integer i -> BigDecimal.valueOf(i);
            case Long l -> BigDecimal.valueOf(l);
            case Double d when Double.isFinite(d) -> BigDecimal.valueOf(d);
            case Float f when Float.isFinite(f) -> new BigDecimal(f.toString());
            case null, default -> null;
        };
    }

    static Predicate<Object> number(long min, long max, boolean integer, boolean exclusiveMin) {
        BigDecimal lower = BigDecimal.valueOf(min);
        BigDecimal upper = BigDecimal.valueOf(max);
        return value -> {
            BigDecimal n = decimal(value);
            return n != null && n.compareTo(lower) >= (exclusiveMin ? 1 : 0) && n.compareTo(upper) <= 0
                    && (!integer || n.stripTrailingZeros().scale() <= 0);
        };
    }

    static Predicate<Object> array(Predicate<Object> item, int min, int max, boolean unique) {
        return value -> {
            if (!(value instanceof List<?> list) || list.size() < min || list.size() > max) return false;
            Set<Object> seen = unique ? new HashSet<>() : null;
            for (Object element : list) {
                if (!item.test(element)) return false;
                if (unique && !seen.add(element instanceof Number ? decimal(element).stripTrailingZeros() : element)) {
                    return false;
                }
            }
            return true;
        };
    }
}
