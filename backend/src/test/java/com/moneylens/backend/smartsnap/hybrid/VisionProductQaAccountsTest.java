package com.moneylens.backend.smartsnap.hybrid;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class VisionProductQaAccountsTest {
    @Test
    void accountCurrencyAndRecordingDateUseItsOwnSettings() {
        var accounts = new VisionProductQaAccounts(Clock.fixed(Instant.parse("2026-12-15T02:00:00Z"), ZoneOffset.UTC));
        assertEquals("VND", accounts.profile(1).currency());
        assertEquals("2026-12-15", accounts.profile(1).recordingDate());
        assertEquals("USD", accounts.profile(2).currency());
        assertEquals("2026-12-14", accounts.profile(2).recordingDate());
        assertEquals(210L, accounts.profile(1).suggestedCategoryIds().get("qa-drinks"));
        assertEquals(210L, accounts.profile(1).suggestedCategoryIds().get("qa-beverage"));
        assertEquals(211L, accounts.profile(1).suggestedCategoryIds().get("qa-food"));
        assertEquals(212L, accounts.profile(1).suggestedCategoryIds().get("qa-personal"));
        assertEquals(213L, accounts.profile(1).suggestedCategoryIds().get("qa-household"));
        assertEquals(214L, accounts.profile(1).suggestedCategoryIds().get("qa-electronics"));
        assertEquals(310L, accounts.profile(2).suggestedCategoryIds().get("qa-drinks"));
        assertEquals(310L, accounts.profile(2).suggestedCategoryIds().get("qa-beverage"));
        assertEquals(311L, accounts.profile(2).suggestedCategoryIds().get("qa-food"));
        assertNull(accounts.profile(2).suggestedCategoryIds().get("qa-electronics"));
    }

    @Test
    void excludesForeignArchivedAndIncomeCategoriesAndLeavesUnknownUnmapped() {
        var accounts = new VisionProductQaAccounts();
        var first = accounts.profile(1);
        assertFalse(first.categories().stream().anyMatch(category -> category.categoryId() == 215
                || category.categoryId() == 216 || category.categoryId() == 310));
        assertTrue(first.categories().stream().anyMatch(category -> category.categoryId() == 213));
        assertNull(accounts.profile(2).suggestedCategoryIds().get("electronics"));
        assertThrows(ResponseStatusException.class, () -> accounts.profile(3));
    }
}
