package com.omni.catalog.support;

import java.text.Normalizer;
import java.util.Locale;
import java.util.function.Predicate;

/** Sinh slug URL từ tên tiếng Việt: "Áo thun Nam Đỏ" → "ao-thun-nam-do". */
public final class Slugs {

    public static final String PATTERN = "^[a-z0-9]+(-[a-z0-9]+)*$";

    private Slugs() {
    }

    public static String of(String text) {
        String s = text.replace('đ', 'd').replace('Đ', 'D');
        s = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        s = s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-+|-+$)", "");
        if (s.isEmpty()) {
            s = "item";
        }
        return s.length() > 150 ? s.substring(0, 150).replaceAll("-+$", "") : s;
    }

    /** Thêm hậu tố -2, -3... cho tới khi chưa bị dùng. */
    public static String unique(String base, Predicate<String> exists) {
        String candidate = base;
        for (int i = 2; exists.test(candidate); i++) {
            candidate = base + "-" + i;
        }
        return candidate;
    }
}
