package com.moneylens.backend.smartsnap.hybrid;

import com.moneylens.backend.category.AuthenticatedUserResolver;
import com.moneylens.backend.category.CategoryRepository;
import com.moneylens.backend.category.CategoryService;
import com.moneylens.backend.category.dto.CategoryResponse;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Account settings and category rows are isolated fixtures; the real CategoryService performs the read. */
final class VisionProductQaAccounts {
    private static final Map<Long, Settings> SETTINGS = Map.of(
            1L, new Settings("VND", "Asia/Ho_Chi_Minh"),
            2L, new Settings("USD", "America/Los_Angeles"));
    private static final Map<String, String> LABELS = Map.ofEntries(
            Map.entry("qa-drinks", "Đồ uống"),
            Map.entry("qa-beverage", "Đồ uống"),
            Map.entry("qa-food", "Thực phẩm"),
            Map.entry("qa-personal", "Chăm sóc cá nhân"),
            Map.entry("qa-household", "Đồ dùng gia đình"),
            Map.entry("qa-electronics", "Thiết bị điện tử"),
            Map.entry("drinks", "Đồ uống"),
            Map.entry("food", "Thực phẩm"),
            Map.entry("personal", "Chăm sóc cá nhân"),
            Map.entry("household", "Đồ dùng gia đình"),
            Map.entry("electronics", "Thiết bị điện tử"));

    private static final List<CategoryRepository.CategoryRow> ROWS = List.of(
            row(210, 1L, "Đồ uống", "EXPENSE", true),
            row(211, 1L, "Thực phẩm", "EXPENSE", true),
            row(212, 1L, "Chăm sóc cá nhân", "EXPENSE", true),
            row(213, null, "Đồ dùng gia đình", "EXPENSE", true),
            row(214, 1L, "Thiết bị điện tử", "EXPENSE", true),
            row(215, 1L, "Đã lưu trữ", "EXPENSE", false),
            row(216, 1L, "Thu nhập QA", "INCOME", true),
            row(310, 2L, "Đồ uống", "EXPENSE", true),
            row(311, 2L, "Thực phẩm", "EXPENSE", true));

    record Settings(String currency, String timeZone) {
        Settings {
            Currency.getInstance(currency);
            ZoneId.of(timeZone);
        }
    }

    record Profile(String currency, String timeZone, String recordingDate, List<CategoryResponse> categories,
                   Map<String, Long> suggestedCategoryIds) {}

    private final Clock clock;
    private final CategoryService categories;

    VisionProductQaAccounts() {
        this(Clock.systemUTC());
    }

    VisionProductQaAccounts(Clock clock) {
        this.clock = clock;
        categories = new CategoryService(new CategoryRepository(null) {
            @Override
            public List<CategoryRow> findVisibleCategories(long userId, String type, boolean includeArchived) {
                return ROWS.stream().filter(row -> (row.userId() == null && row.active())
                                || Long.valueOf(userId).equals(row.userId()))
                        .filter(row -> includeArchived || row.active())
                        .filter(row -> type == null || type.equals(row.type())).toList();
            }
        }, new AuthenticatedUserResolver());
    }

    Profile profile(long userId) {
        Settings settings = SETTINGS.get(userId);
        if (settings == null) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Isolated QA account required");
        List<CategoryResponse> available = categories.listForSubject(Long.toString(userId), "EXPENSE", false)
                .stream().filter(category -> category.active() && !category.archived()).toList();
        var mappings = new java.util.HashMap<String, Long>();
        // Canonical numeric IDs are scoped to this account's visible, active expense rows.
        available.forEach(category -> mappings.put(Long.toString(category.categoryId()), category.categoryId()));
        LABELS.forEach((key, name) -> {
            var matches = available.stream().filter(category -> category.name().equalsIgnoreCase(name)).toList();
            if (matches.size() == 1) mappings.put(key, matches.getFirst().categoryId());
        });
        return new Profile(settings.currency(), settings.timeZone(),
                LocalDate.now(clock.withZone(ZoneId.of(settings.timeZone()))).toString(), available, Map.copyOf(mappings));
    }

    private static CategoryRepository.CategoryRow row(long id, Long owner, String name, String type, boolean active) {
        return new CategoryRepository.CategoryRow(id, owner, name, type, "category", "#668888", false, active);
    }
}
