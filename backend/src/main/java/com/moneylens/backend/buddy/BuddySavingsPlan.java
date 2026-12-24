package com.moneylens.backend.buddy;

import java.text.NumberFormat;
import java.util.Locale;
import java.util.regex.Pattern;

/** Computes only explicitly hypothetical VND/day plans; never reads account data. */
final class BuddySavingsPlan {
    private static final Pattern AMOUNT = Pattern.compile("(\\d{1,3}(?:[.,]\\d{3})+|\\d+)\\s*(?:đ|vnd)", Pattern.CASE_INSENSITIVE);
    private static final Pattern DAYS = Pattern.compile("(\\d{1,4})\\s*ngày", Pattern.CASE_INSENSITIVE);
    private BuddySavingsPlan() {}

    static String forQuestion(String question) {
        String q = question.toLowerCase(Locale.forLanguageTag("vi-VN"));
        if (!q.contains("giả định") && !q.contains("ví dụ")) return null;
        var amountMatch = AMOUNT.matcher(q);
        var daysMatch = DAYS.matcher(q);
        if (!amountMatch.find() || !daysMatch.find()) return null;
        long amount;
        int days;
        try {
            amount = Long.parseLong(amountMatch.group(1).replace(".", "").replace(",", ""));
            days = Integer.parseInt(daysMatch.group(1));
        } catch (NumberFormatException e) {
            return null;
        }
        if (amount <= 0 || days <= 0 || days > 3650) return null;
        long perDay = amount / days + (amount % days == 0 ? 0 : 1);
        var format = NumberFormat.getIntegerInstance(Locale.forLanguageTag("vi-VN"));
        return "Kế hoạch giả định: " + format.format(amount) + "đ trong " + days
                + " ngày; cần tối thiểu " + format.format(perDay) + "đ/ngày (làm tròn lên).";
    }
}
