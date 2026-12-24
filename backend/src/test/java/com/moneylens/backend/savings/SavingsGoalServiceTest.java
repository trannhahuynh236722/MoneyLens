package com.moneylens.backend.savings;

import com.moneylens.backend.category.AuthenticatedUserResolver;
import com.moneylens.backend.savings.SavingsGoalRepository.SavingsGoalRow;
import com.moneylens.backend.savings.dto.ArchiveSavingsGoalRequest;
import com.moneylens.backend.savings.dto.CreateSavingsGoalRequest;
import com.moneylens.backend.savings.dto.SavingsGoalCalculationStatus;
import com.moneylens.backend.savings.dto.SavingsGoalStatus;
import com.moneylens.backend.savings.dto.UpdateSavingsGoalRequest;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SavingsGoalServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-29T10:00:00Z");

    private final SavingsGoalRepository repository = mock(SavingsGoalRepository.class);
    private final SavingsGoalService service = new SavingsGoalService(
            repository, new AuthenticatedUserResolver());

    @Test
    void rejectsInvalidSubjectsAndMalformedInputsBeforeAcquiringLocks() {
        for (String badSubject : new String[]{null, "", "abc", "0", "-1"}) {
            var ex = assertThrows(ResponseStatusException.class, () -> service.createForSubject(
                    badSubject,
                    new CreateSavingsGoalRequest("Bike", BigDecimal.valueOf(5000000), null, "2027-01-01",
                            "car", 0, null, null)));
            assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        }

        List<CreateSavingsGoalRequest> badRequests = List.of(
                new CreateSavingsGoalRequest(null, BigDecimal.TEN, null, "2027-01-01", null, null, null, null),
                new CreateSavingsGoalRequest("   ", BigDecimal.TEN, null, "2027-01-01", null, null, null, null),
                new CreateSavingsGoalRequest("a".repeat(51), BigDecimal.TEN, null, "2027-01-01", null, null, null, null),
                new CreateSavingsGoalRequest("Bad\u0000Name", BigDecimal.TEN, null, "2027-01-01", null, null, null, null),
                new CreateSavingsGoalRequest("Goal", null, null, "2027-01-01", null, null, null, null),
                new CreateSavingsGoalRequest("Goal", BigDecimal.ZERO, null, "2027-01-01", null, null, null, null),
                new CreateSavingsGoalRequest("Goal", BigDecimal.valueOf(-100), null, "2027-01-01", null, null, null, null),
                new CreateSavingsGoalRequest("Goal", new BigDecimal("1000.50"), null, "2027-01-01", null, null, null, null),
                new CreateSavingsGoalRequest("Goal", new BigDecimal("1000000000000000"), null, "2027-01-01", null, null, null, null),
                new CreateSavingsGoalRequest("Goal", BigDecimal.TEN, BigDecimal.valueOf(-1), "2027-01-01", null, null, null, null),
                new CreateSavingsGoalRequest("Goal", BigDecimal.TEN, new BigDecimal("100.25"), "2027-01-01", null, null, null, null),
                new CreateSavingsGoalRequest("Goal", BigDecimal.TEN, new BigDecimal("1000000000000000"), "2027-01-01", null, null, null, null),
                new CreateSavingsGoalRequest("Goal", BigDecimal.TEN, null, null, null, null, null, null),
                new CreateSavingsGoalRequest("Goal", BigDecimal.TEN, null, " ", null, null, null, null),
                new CreateSavingsGoalRequest("Goal", BigDecimal.TEN, null, "2026-2-5", null, null, null, null),
                new CreateSavingsGoalRequest("Goal", BigDecimal.TEN, null, "2026-02-30", null, null, null, null),
                new CreateSavingsGoalRequest("Goal", BigDecimal.TEN, null, "2025-02-29", null, null, null, null),
                new CreateSavingsGoalRequest("Goal", BigDecimal.TEN, null, "0999-01-01", null, null, null, null),
                new CreateSavingsGoalRequest("Goal", BigDecimal.TEN, null, "2027-01-01", "  ", null, null, null),
                new CreateSavingsGoalRequest("Goal", BigDecimal.TEN, null, "2027-01-01", "k".repeat(81), null, null, null),
                new CreateSavingsGoalRequest("Goal", BigDecimal.TEN, null, "2027-01-01", "bad|icon", null, null, null),
                new CreateSavingsGoalRequest("Goal", BigDecimal.TEN, null, "2027-01-01", "target", -1, null, null),
                new CreateSavingsGoalRequest("Goal", BigDecimal.TEN, null, "2027-01-01", "target", 7, null, null),
                new CreateSavingsGoalRequest("Goal", BigDecimal.TEN, null, "2027-01-01", "target", 0, "n".repeat(501), null),
                new CreateSavingsGoalRequest("Goal", BigDecimal.TEN, null, "2027-01-01", "target", 0, null, "not-a-uuid")
        );
        for (CreateSavingsGoalRequest req : badRequests) {
            var ex = assertThrows(ResponseStatusException.class, () -> service.createForSubject("101", req),
                    "Expected 400 for request: " + req);
            assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        }

        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.getForSubject("101", 0L)).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.updateForSubject("101", -1L,
                        new UpdateSavingsGoalRequest("Goal", BigDecimal.TEN, null, "2027-01-01", null, null, null)))
                .getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                () -> service.archiveForSubject("101", 1L, new ArchiveSavingsGoalRequest(null))).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                () -> service.listForSubject("101", false, null, "UNKNOWN")).getStatusCode());

        verifyNoInteractions(repository);
    }

    @Test
    void enforcesLockOrderClientUuidIdempotencyAndConflictHandling() {
        String rawUuid = "11111111-2222-4333-8444-555555555555";
        String upperUuid = rawUuid.toUpperCase();
        var targetDate = LocalDate.of(2027, 8, 15);
        var savedRow = new SavingsGoalRow(
                10L, 101L, rawUuid, "House Downpayment", 500_000_000L, 100_000_000L,
                targetDate, "house", 4, "Save steadily", true, NOW, NOW);

        when(repository.lockUser(101L)).thenReturn(true);
        when(repository.findByUserIdAndClientUuid(101L, rawUuid)).thenReturn(Optional.empty());
        when(repository.insertGoal(
                101L, rawUuid, "House Downpayment", 500_000_000L, 100_000_000L,
                targetDate, "house", 4, "Save steadily")).thenReturn(10L);
        when(repository.findByIdAndUserId(10L, 101L)).thenReturn(Optional.of(savedRow));

        var created = service.createForSubject("101", new CreateSavingsGoalRequest(
                "  House Downpayment ", new BigDecimal("500000000.00"), new BigDecimal("100000000"),
                "2027-08-15", "house", 4, "  Save steadily ", upperUuid));
        assertTrue(created.created());
        assertEquals(10L, created.goal().goalId());
        assertEquals(rawUuid, created.goal().clientUuid());
        assertEquals("#E3F3ED", created.goal().colorHex());
        assertEquals(0, new BigDecimal("20.00").compareTo(created.goal().progress()));
        assertEquals(0, new BigDecimal("0.2000").compareTo(created.goal().progressRatio()));
        assertEquals(400_000_000L, created.goal().remainingAmount());
        assertEquals(SavingsGoalStatus.IN_PROGRESS, created.goal().status());

        InOrder order = inOrder(repository);
        order.verify(repository).lockUser(101L);
        order.verify(repository).findByUserIdAndClientUuid(101L, rawUuid);
        order.verify(repository).insertGoal(
                101L, rawUuid, "House Downpayment", 500_000_000L, 100_000_000L,
                targetDate, "house", 4, "Save steadily");

        // Same UUID + identical normalized payload -> idempotent replay (created=false)
        when(repository.findByUserIdAndClientUuid(101L, rawUuid)).thenReturn(Optional.of(savedRow));
        var replayed = service.createForSubject("101", new CreateSavingsGoalRequest(
                "House Downpayment", new BigDecimal("500000000"), new BigDecimal("100000000"),
                "2027-08-15", "house", 4, "Save steadily", rawUuid));
        assertFalse(replayed.created());
        assertEquals(10L, replayed.goal().goalId());

        // Same UUID + conflicting payload -> 409 Conflict
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service.createForSubject("101", new CreateSavingsGoalRequest(
                        "Different Goal", new BigDecimal("500000000"), new BigDecimal("100000000"),
                        "2027-08-15", "house", 4, "Save steadily", rawUuid))).getStatusCode());

        // DB duplicate key fallback -> 409 Conflict
        String uuid2 = "22222222-2222-4333-8444-555555555555";
        when(repository.findByUserIdAndClientUuid(101L, uuid2)).thenReturn(Optional.empty());
        when(repository.insertGoal(eq(101L), eq(uuid2), anyString(), anyLong(), anyLong(), any(), anyString(), anyInt(), any()))
                .thenThrow(new DuplicateKeyException("uq_sg_user_client_uuid"));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service.createForSubject("101", new CreateSavingsGoalRequest(
                        "Race", BigDecimal.TEN, null, "2027-08-15", null, null, null, uuid2))).getStatusCode());
    }

    @Test
    void derivesProgressAndStatusAccuratelyIncludingBoundaryAmountsAndArchivePrecedence() {
        var date = LocalDate.of(2027, 12, 31);

        // 0% progress
        var zero = SavingsGoalService.toResponse(new SavingsGoalRow(
                1L, 101L, null, "Zero", 1_000_000L, 0L, date, "target", 0, null, true, NOW, NOW));
        assertEquals(0L, zero.totalSaved());
        assertEquals(1_000_000L, zero.remainingAmount());
        assertEquals(0, new BigDecimal("0.00").compareTo(zero.progress()));
        assertEquals(0, new BigDecimal("0.0000").compareTo(zero.progressRatio()));
        assertEquals(SavingsGoalStatus.IN_PROGRESS, zero.status());

        // Initial == target -> 100%, remaining 0, COMPLETED
        var exact = SavingsGoalService.toResponse(new SavingsGoalRow(
                2L, 101L, null, "Exact", 5_000_000L, 5_000_000L, date, "target", 1, null, true, NOW, NOW));
        assertEquals(5_000_000L, exact.totalSaved());
        assertEquals(0L, exact.remainingAmount());
        assertEquals(0, new BigDecimal("100.00").compareTo(exact.progress()));
        assertEquals(0, new BigDecimal("1.0000").compareTo(exact.progressRatio()));
        assertEquals(SavingsGoalStatus.COMPLETED, exact.status());

        // Initial > target -> capped at 100%, remaining 0, COMPLETED
        var over = SavingsGoalService.toResponse(new SavingsGoalRow(
                3L, 101L, null, "Over", 5_000_000L, 7_500_000L, date, "target", 2, null, true, NOW, NOW));
        assertEquals(7_500_000L, over.totalSaved());
        assertEquals(0L, over.remainingAmount());
        assertEquals(0, new BigDecimal("100.00").compareTo(over.progress()));
        assertEquals(0, new BigDecimal("1.0000").compareTo(over.progressRatio()));
        assertEquals(SavingsGoalStatus.COMPLETED, over.status());

        // Archived overrides COMPLETED
        var archivedCompleted = SavingsGoalService.toResponse(new SavingsGoalRow(
                4L, 101L, null, "ArchivedDone", 5_000_000L, 7_500_000L, date, "target", 3, null, false, NOW, NOW));
        assertEquals(SavingsGoalStatus.ARCHIVED, archivedCompleted.status());
        assertTrue(archivedCompleted.archived());
        assertFalse(archivedCompleted.active());
        assertEquals(0, new BigDecimal("100.00").compareTo(archivedCompleted.progress()));

        // Maximum supported VND amount (999_999_999_999_999L)
        var maxRow = SavingsGoalService.toResponse(new SavingsGoalRow(
                5L, 101L, null, "Max", SavingsGoalService.MAX_AMOUNT_VND, 1L, date, "target", 6, null, true, NOW, NOW));
        assertEquals(SavingsGoalService.MAX_AMOUNT_VND, maxRow.targetAmount());
        assertEquals(1L, maxRow.totalSaved());
        assertEquals(SavingsGoalService.MAX_AMOUNT_VND - 1L, maxRow.remainingAmount());
        assertEquals(0, new BigDecimal("0.00").compareTo(maxRow.progress()));
        assertEquals(SavingsGoalStatus.IN_PROGRESS, maxRow.status());
        assertEquals(SavingsGoalCalculationStatus.AVAILABLE, maxRow.calculationStatus());

        // Contributions sum included in totalSaved, remainingAmount, progress, and status
        var withContrib = SavingsGoalService.toResponse(new SavingsGoalRow(
                6L, 101L, null, "WithContrib", 10_000_000L, 2_000_000L, date, "target", 0, null, true, NOW, NOW,
                BigDecimal.valueOf(8_500_000L)));
        assertEquals(8_500_000L, withContrib.contributionsAmount());
        assertEquals(10_500_000L, withContrib.totalSaved());
        assertEquals(0L, withContrib.remainingAmount());
        assertEquals(0, new BigDecimal("100.00").compareTo(withContrib.progress()));
        assertEquals(SavingsGoalStatus.COMPLETED, withContrib.status());
        assertEquals(SavingsGoalCalculationStatus.AVAILABLE, withContrib.calculationStatus());

        // Overflow detected before converting to Long -> UNAVAILABLE_OVERFLOW (never silently clamped to 0)
        var overflowRow = SavingsGoalService.toResponse(
                new SavingsGoalRow(7L, 101L, null, "Overflow", 1_000_000L, 10L, date, "target", 0, null, true, NOW, NOW),
                BigDecimal.valueOf(Long.MAX_VALUE));
        assertEquals(SavingsGoalCalculationStatus.UNAVAILABLE_OVERFLOW, overflowRow.calculationStatus());
        assertNotNull(overflowRow.calculationMessage());
        assertNull(overflowRow.contributionsAmount());
        assertNull(overflowRow.totalSaved());
        assertNull(overflowRow.remainingAmount());
        assertNull(overflowRow.progress());
        assertNull(overflowRow.progressRatio());
        assertEquals(SavingsGoalStatus.COMPLETED, overflowRow.status());
    }

    @Test
    void enforcesOwnershipOnReadUpdateAndArchiveAndHasNoWalletOrContributionDependencies() {
        var foreignRow = new SavingsGoalRow(
                99L, 202L, null, "User B Goal", 1_000_000L, 0L,
                LocalDate.of(2027, 1, 1), "target", 0, null, true, NOW, NOW);

        when(repository.lockUser(101L)).thenReturn(true);
        when(repository.findByIdAndUserId(99L, 101L)).thenReturn(Optional.empty());
        when(repository.findByIdForUpdate(99L)).thenReturn(Optional.of(foreignRow));

        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.getForSubject("101", 99L)).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.updateForSubject("101", 99L,
                        new UpdateSavingsGoalRequest("Hack", BigDecimal.TEN, null, "2027-01-01", null, null, null)))
                .getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.archiveForSubject("101", 99L, new ArchiveSavingsGoalRequest(true)))
                .getStatusCode());

        // Verify SavingsGoalService constructor depends strictly on SavingsGoalRepository and AuthenticatedUserResolver
        var ctors = SavingsGoalService.class.getDeclaredConstructors();
        assertEquals(1, ctors.length);
        assertArrayEquals(new Class<?>[]{SavingsGoalRepository.class, AuthenticatedUserResolver.class},
                ctors[0].getParameterTypes());
    }
}
