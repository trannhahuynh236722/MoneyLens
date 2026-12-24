package com.moneylens.backend.smartsnap.hybrid;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.LinkedHashSet;

/** Resolves only exact, unique labels/aliases within an already owner-filtered active category map. */
final class VisionProductCategoryNormalizer {
    // Labels from existing taxonomy; deliberately no production IDs or QA-to-production ID constants.
    private static final List<Set<String>> LABEL_GROUPS = List.of(
            Set.of("điện tử", "thiết bị điện tử"),
            Set.of("thực phẩm"),
            Set.of("đồ uống"),
            Set.of("chăm sóc cá nhân"),
            Set.of("đồ dùng gia đình", "đồ gia dụng"));

    record Resolution(String categoryId, String status) {}

    static Resolution resolve(String value, Map<String, String> activeCategories) {
        if (value == null) return new Resolution(null, "MISSING");
        if (value.length() > 120 || value.codePoints().anyMatch(c ->
                Character.getType(c) == Character.FORMAT
                        || (Character.isISOControl(c) && !Character.isWhitespace(c)))) {
            throw new IllegalArgumentException("Invalid category text");
        }
        // Preserve exact canonical IDs, even when another label happens to equal an ID.
        if (activeCategories.containsKey(value)) return new Resolution(value, "CANONICAL_ID");
        String normalized = normalize(value);
        if (normalized.isEmpty()) return new Resolution(null, "MISSING");
        Set<String> matches = new LinkedHashSet<>();
        activeCategories.forEach((id, label) -> {
            if (normalized.equals(normalize(id)) || normalized.equals(normalize(label))
                    || sameLabelGroup(normalized, normalize(label))) matches.add(id);
        });
        if (matches.size() == 1) return new Resolution(matches.iterator().next(), "UNIQUE_EXACT_LABEL_OR_ALIAS");
        return new Resolution(null, matches.isEmpty() ? "UNAVAILABLE" : "AMBIGUOUS");
    }

    static String normalize(String value) {
        if (value == null) return "";
        String text = Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        StringBuilder result = new StringBuilder();
        boolean space = false;
        for (int c : text.codePoints().toArray()) {
            if (Character.isWhitespace(c) || Character.isSpaceChar(c)) {
                space = result.length() > 0;
            } else {
                if (space) result.append(' ');
                result.appendCodePoint(c);
                space = false;
            }
        }
        return result.toString();
    }

    private static boolean sameLabelGroup(String left, String right) {
        return LABEL_GROUPS.stream().anyMatch(group -> group.contains(left) && group.contains(right));
    }
}
