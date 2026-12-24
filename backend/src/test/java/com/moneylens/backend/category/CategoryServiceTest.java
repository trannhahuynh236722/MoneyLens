package com.moneylens.backend.category;

import com.moneylens.backend.category.CategoryRepository.CategoryRow;
import com.moneylens.backend.category.dto.ArchiveCategoryRequest;
import com.moneylens.backend.category.dto.CreateCategoryRequest;
import com.moneylens.backend.category.dto.UpdateCategoryRequest;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CategoryServiceTest {

    private final CategoryRepository repository = mock(CategoryRepository.class);
    private final CategoryService service = new CategoryService(repository, new AuthenticatedUserResolver());

    @Test
    void listResolvesOwnerFromSubjectOnly() {
        when(repository.findVisibleCategories(101L, "EXPENSE", false)).thenReturn(List.of(
                new CategoryRow(10L, null, "Shared", "EXPENSE", "food", "#FFE9CF", false, true),
                new CategoryRow(11L, 101L, "Coffee", "EXPENSE", "food", "#E3F1FF", true, true)
        ));

        var result = service.listForSubject("101", "EXPENSE", false);
        assertEquals(2, result.size());
        assertTrue(result.get(0).systemCategory());
        assertEquals("SYSTEM", result.get(0).ownership());
        assertFalse(result.get(1).systemCategory());
        assertEquals("USER", result.get(1).ownership());
        assertTrue(result.get(1).defaultCategory());
    }

    @Test
    void rejectsInvalidSubjectAndTypeFilterBeforeRepository() {
        for (String badSubject : new String[] { null, "", "abc", "0", "-5", "9223372036854775808" }) {
            var ex = assertThrows(ResponseStatusException.class,
                    () -> service.listForSubject(badSubject, null, true));
            assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        }
        var typeEx = assertThrows(ResponseStatusException.class,
                () -> service.listForSubject("101", "TRANSFER", true));
        assertEquals(HttpStatus.BAD_REQUEST, typeEx.getStatusCode());
        verifyNoInteractions(repository);
    }

    @Test
    void createValidIncomeAndExpenseCategories() {
        when(repository.lockUser(101L)).thenReturn(true);
        when(repository.findUserCategories(101L)).thenReturn(List.of());
        when(repository.insertUserCategory(101L, "Salary", "INCOME", "wallet", "#E3F3ED", false)).thenReturn(20L);
        when(repository.findByIdAndUserId(20L, 101L)).thenReturn(Optional.of(
                new CategoryRow(20L, 101L, "Salary", "INCOME", "wallet", "#E3F3ED", false, true)));

        var income = service.createForSubject("101",
                new CreateCategoryRequest("INCOME", "  Salary ", " wallet ", "#e3f3ed", false));
        assertEquals("Salary", income.name());
        assertEquals("INCOME", income.type());
        assertEquals("#E3F3ED", income.colorHex());
        assertFalse(income.defaultCategory());

        when(repository.findUserCategories(101L)).thenReturn(List.of(
                new CategoryRow(19L, 101L, "Old Default", "EXPENSE", "food", "#FFE9CF", true, true)));
        when(repository.insertUserCategory(101L, "Snacks", "EXPENSE", "food", "#FFE9CF", true)).thenReturn(21L);
        when(repository.findByIdAndUserId(21L, 101L)).thenReturn(Optional.of(
                new CategoryRow(21L, 101L, "Snacks", "EXPENSE", "food", "#FFE9CF", true, true)));

        var expense = service.createForSubject("101",
                new CreateCategoryRequest("EXPENSE", "Snacks", "food", "#FFE9CF", true));
        assertTrue(expense.defaultCategory());
        verify(repository).clearDefaultExpenseCategory(101L);
    }

    @Test
    void createRejectsInvalidNamesTypesColorsAndIncomeDefault() {
        List<CreateCategoryRequest> bad = List.of(
                new CreateCategoryRequest("OTHER", "Valid", null, null, false),
                new CreateCategoryRequest(null, "Valid", null, null, false),
                new CreateCategoryRequest("EXPENSE", "   ", null, null, false),
                new CreateCategoryRequest("EXPENSE", "a".repeat(81), null, null, false),
                new CreateCategoryRequest("EXPENSE", "Valid", "   ", null, false),
                new CreateCategoryRequest("EXPENSE", "Valid", "a".repeat(81), null, false),
                new CreateCategoryRequest("EXPENSE", "Valid", null, "FFE9CF", false),
                new CreateCategoryRequest("EXPENSE", "Valid", null, "#GGGGGG", false),
                new CreateCategoryRequest("INCOME", "Salary", null, null, true)
        );
        for (var req : bad) {
            var ex = assertThrows(ResponseStatusException.class, () -> service.createForSubject("101", req));
            assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        }
        verifyNoInteractions(repository);
    }

    @Test
    void createRejectsDuplicateNameCaseInsensitiveAndDbDuplicateKey() {
        when(repository.lockUser(101L)).thenReturn(true);
        when(repository.findUserCategories(101L)).thenReturn(List.of(
                new CategoryRow(11L, 101L, "Coffee", "EXPENSE", null, null, false, true)));

        var dupEx = assertThrows(ResponseStatusException.class, () -> service.createForSubject("101",
                new CreateCategoryRequest("EXPENSE", "coffee", null, null, false)));
        assertEquals(HttpStatus.CONFLICT, dupEx.getStatusCode());
        verify(repository, never()).insertUserCategory(anyLong(), any(), any(), any(), any(), anyBoolean());

        when(repository.findUserCategories(101L)).thenReturn(List.of());
        when(repository.insertUserCategory(anyLong(), any(), any(), any(), any(), anyBoolean()))
                .thenThrow(new DuplicateKeyException("uq_user_category"));
        var dbDupEx = assertThrows(ResponseStatusException.class, () -> service.createForSubject("101",
                new CreateCategoryRequest("EXPENSE", "Ăn uống", null, null, false)));
        assertEquals(HttpStatus.CONFLICT, dbDupEx.getStatusCode());
    }

    @Test
    void updateEnforcesOwnershipSystemProtectionAndReferencedCategoryRestrictions() {
        when(repository.lockUser(101L)).thenReturn(true);
        when(repository.findUserCategories(101L)).thenReturn(List.of(
                new CategoryRow(11L, 101L, "Coffee", "EXPENSE", "food", "#FFE9CF", false, true)));

        // System category -> 403
        when(repository.findByIdForUpdate(10L)).thenReturn(Optional.of(
                new CategoryRow(10L, null, "System", "EXPENSE", null, null, false, true)));
        var sysEx = assertThrows(ResponseStatusException.class, () -> service.updateForSubject("101", 10L,
                new UpdateCategoryRequest("EXPENSE", "Renamed", null, null, false)));
        assertEquals(HttpStatus.FORBIDDEN, sysEx.getStatusCode());

        // Foreign category -> 404
        when(repository.findByIdForUpdate(12L)).thenReturn(Optional.of(
                new CategoryRow(12L, 202L, "Other", "EXPENSE", null, null, false, true)));
        var foreignEx = assertThrows(ResponseStatusException.class, () -> service.updateForSubject("101", 12L,
                new UpdateCategoryRequest("EXPENSE", "Renamed", null, null, false)));
        assertEquals(HttpStatus.NOT_FOUND, foreignEx.getStatusCode());

        // Referenced category cannot change name or type -> 409
        when(repository.findByIdForUpdate(11L)).thenReturn(Optional.of(
                new CategoryRow(11L, 101L, "Coffee", "EXPENSE", "food", "#FFE9CF", false, true)));
        when(repository.isReferencedByActiveTransactions(11L, 101L)).thenReturn(true);
        var renameEx = assertThrows(ResponseStatusException.class, () -> service.updateForSubject("101", 11L,
                new UpdateCategoryRequest("EXPENSE", "Tea", "food", "#FFE9CF", false)));
        assertEquals(HttpStatus.CONFLICT, renameEx.getStatusCode());

        var typeEx = assertThrows(ResponseStatusException.class, () -> service.updateForSubject("101", 11L,
                new UpdateCategoryRequest("INCOME", "Coffee", "food", "#FFE9CF", false)));
        assertEquals(HttpStatus.CONFLICT, typeEx.getStatusCode());

        // Referenced category CAN update iconKey, colorHex, and defaultCategory when name & type unchanged
        when(repository.updateUserCategory(11L, 101L, "Coffee", "EXPENSE", "car", "#E3F1FF", true)).thenReturn(1);
        when(repository.findByIdAndUserId(11L, 101L)).thenReturn(Optional.of(
                new CategoryRow(11L, 101L, "Coffee", "EXPENSE", "car", "#E3F1FF", true, true)));
        var updated = service.updateForSubject("101", 11L,
                new UpdateCategoryRequest("EXPENSE", "Coffee", "car", "#E3F1FF", true));
        assertEquals("car", updated.iconKey());
        assertEquals("#E3F1FF", updated.colorHex());
        assertTrue(updated.defaultCategory());
    }

    @Test
    void defaultExpenseCategoryCannotBeUnsetWithoutFallbackAndArchivePromotesNextActiveUserExpense() {
        when(repository.lockUser(101L)).thenReturn(true);
        var cat11 = new CategoryRow(11L, 101L, "Coffee", "EXPENSE", "food", null, true, true);
        var cat15 = new CategoryRow(15L, 101L, "Dining", "EXPENSE", "food", null, false, true);
        when(repository.findUserCategories(101L)).thenReturn(List.of(cat11, cat15));
        when(repository.findByIdForUpdate(11L)).thenReturn(Optional.of(cat11));
        when(repository.findFirstOtherActiveUserExpenseCategory(101L, 11L)).thenReturn(Optional.empty());
        when(repository.existsActiveSystemDefaultExpense()).thenReturn(false);

        var unsetEx = assertThrows(ResponseStatusException.class, () -> service.updateForSubject("101", 11L,
                new UpdateCategoryRequest("EXPENSE", "Coffee", "food", null, false)));
        assertEquals(HttpStatus.CONFLICT, unsetEx.getStatusCode());

        // Archiving promotes cat15 when available
        when(repository.countOtherActiveVisibleCategories(101L, "EXPENSE", 11L)).thenReturn(1);
        when(repository.findFirstOtherActiveUserExpenseCategory(101L, 11L)).thenReturn(Optional.of(15L));
        when(repository.updateArchiveState(11L, 101L, false, false)).thenReturn(1);
        when(repository.findByIdAndUserId(11L, 101L)).thenReturn(Optional.of(
                new CategoryRow(11L, 101L, "Coffee", "EXPENSE", "food", null, false, false)));

        var archived = service.archiveForSubject("101", 11L, new ArchiveCategoryRequest(true));
        assertTrue(archived.archived());
        assertFalse(archived.defaultCategory());
        verify(repository).setDefaultCategory(15L, 101L, true);
    }

    @Test
    void archiveRejectsLastActiveCategoryOfTypeAndAllowsRestore() {
        when(repository.lockUser(101L)).thenReturn(true);
        var cat14 = new CategoryRow(14L, 101L, "Salary", "INCOME", null, null, false, true);
        when(repository.findByIdForUpdate(14L)).thenReturn(Optional.of(cat14));
        when(repository.countOtherActiveVisibleCategories(101L, "INCOME", 14L)).thenReturn(0);

        var lastEx = assertThrows(ResponseStatusException.class,
                () -> service.archiveForSubject("101", 14L, new ArchiveCategoryRequest(true)));
        assertEquals(HttpStatus.CONFLICT, lastEx.getStatusCode());

        var archivedRow = new CategoryRow(13L, 101L, "Old", "EXPENSE", null, null, false, false);
        when(repository.findByIdForUpdate(13L)).thenReturn(Optional.of(archivedRow));
        when(repository.updateArchiveState(13L, 101L, true, false)).thenReturn(1);
        when(repository.findByIdAndUserId(13L, 101L)).thenReturn(Optional.of(
                new CategoryRow(13L, 101L, "Old", "EXPENSE", null, null, false, true)));

        var restored = service.archiveForSubject("101", 13L, new ArchiveCategoryRequest(false));
        assertTrue(restored.active());
        assertFalse(restored.archived());
    }
}
