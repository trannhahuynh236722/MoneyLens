package com.moneylens.backend.savings;

import com.moneylens.backend.category.AuthenticatedUserResolver;
import com.moneylens.backend.savings.SavingsContributionRepository.GoalOwnerRow;
import com.moneylens.backend.savings.SavingsContributionRepository.SavingsContributionRow;
import com.moneylens.backend.savings.SavingsContributionRepository.WalletOwnerRow;
import com.moneylens.backend.savings.dto.CreateSavingsContributionRequest;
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

class SavingsContributionServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-29T10:00:00Z");

    private final SavingsContributionRepository repository = mock(SavingsContributionRepository.class);
    private final SavingsContributionService service = new SavingsContributionService(
            repository, new AuthenticatedUserResolver());

    @Test
    void rejectsInvalidSubjectsAndMalformedInputsBeforeAcquiringLocks() {
        for (String badSubject : new String[]{null, "", "abc", "0", "-1"}) {
            var ex = assertThrows(ResponseStatusException.class, () -> service.createForSubject(
                    badSubject, 10L,
                    new CreateSavingsContributionRequest(BigDecimal.TEN, "2026-11-29", null, null, null)));
            assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        }

        List<CreateSavingsContributionRequest> badRequests = List.of(
                new CreateSavingsContributionRequest(null, "2026-11-29", null, null, null),
                new CreateSavingsContributionRequest(BigDecimal.ZERO, "2026-11-29", null, null, null),
                new CreateSavingsContributionRequest(BigDecimal.valueOf(-50), "2026-11-29", null, null, null),
                new CreateSavingsContributionRequest(new BigDecimal("100.50"), "2026-11-29", null, null, null),
                new CreateSavingsContributionRequest(new BigDecimal("1000000000000000"), "2026-11-29", null, null, null),
                new CreateSavingsContributionRequest(BigDecimal.TEN, null, null, null, null),
                new CreateSavingsContributionRequest(BigDecimal.TEN, " ", null, null, null),
                new CreateSavingsContributionRequest(BigDecimal.TEN, "2026-2-5", null, null, null),
                new CreateSavingsContributionRequest(BigDecimal.TEN, "2026-02-30", null, null, null),
                new CreateSavingsContributionRequest(BigDecimal.TEN, "2025-02-29", null, null, null),
                new CreateSavingsContributionRequest(BigDecimal.TEN, "2026-11-29", "n".repeat(501), null, null),
                new CreateSavingsContributionRequest(BigDecimal.TEN, "2026-11-29", "bad\u0000note", null, null),
                new CreateSavingsContributionRequest(BigDecimal.TEN, "2026-11-29", null, "not-a-uuid", null),
                new CreateSavingsContributionRequest(BigDecimal.TEN, "2026-11-29", null, null, 0L),
                new CreateSavingsContributionRequest(BigDecimal.TEN, "2026-11-29", null, null, -3L)
        );
        for (CreateSavingsContributionRequest req : badRequests) {
            var ex = assertThrows(ResponseStatusException.class,
                    () -> service.createForSubject("101", 10L, req),
                    "Expected 400 for request: " + req);
            assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        }

        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.listForSubject("101", 0L)).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.getForSubject("101", 10L, 0L)).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.deleteForSubject("101", 10L, -1L)).getStatusCode());

        verifyNoInteractions(repository);
    }

    @Test
    void enforcesLockOrderWalletMetadataIdempotencyDeletedUuidConflictAndOverflowGuard() {
        String rawUuid = "11111111-2222-4333-8444-555555555555";
        var date = LocalDate.of(2026, 11, 29);
        var activeGoal = new GoalOwnerRow(10L, 101L, 1_000_000L, true);
        var activeWallet = new WalletOwnerRow(5L, 101L, true);
        var savedRow = new SavingsContributionRow(
                88L, 101L, 10L, rawUuid, 500_000L, date, "Monthly save", 5L, NOW, NOW, null);

        when(repository.lockUser(101L)).thenReturn(true);
        when(repository.findByUserIdAndClientUuid(101L, rawUuid)).thenReturn(Optional.empty());
        when(repository.findGoalForUpdate(10L)).thenReturn(Optional.of(activeGoal));
        when(repository.findWalletForUpdate(5L)).thenReturn(Optional.of(activeWallet));
        when(repository.sumActiveContributionsForGoal(10L, 101L)).thenReturn(BigDecimal.ZERO);
        when(repository.insertContribution(101L, 10L, rawUuid, 500_000L, date, "Monthly save", 5L))
                .thenReturn(88L);
        when(repository.findActiveByIdGoalIdAndUserId(88L, 10L, 101L)).thenReturn(Optional.of(savedRow));

        var created = service.createForSubject("101", 10L, new CreateSavingsContributionRequest(
                new BigDecimal("500000.00"), "2026-11-29", "  Monthly save  ", rawUuid.toUpperCase(), 5L));
        assertTrue(created.created());
        assertEquals(88L, created.contribution().contributionId());
        assertEquals(5L, created.contribution().walletId());
        assertEquals("Monthly save", created.contribution().note());

        InOrder order = inOrder(repository);
        order.verify(repository).lockUser(101L);
        order.verify(repository).findByUserIdAndClientUuid(101L, rawUuid);
        order.verify(repository).findGoalForUpdate(10L);
        order.verify(repository).findWalletForUpdate(5L);
        order.verify(repository).sumActiveContributionsForGoal(10L, 101L);
        order.verify(repository).insertContribution(101L, 10L, rawUuid, 500_000L, date, "Monthly save", 5L);

        // Same UUID + identical payload -> idempotent replay
        when(repository.findByUserIdAndClientUuid(101L, rawUuid)).thenReturn(Optional.of(savedRow));
        var replayed = service.createForSubject("101", 10L, new CreateSavingsContributionRequest(
                BigDecimal.valueOf(500_000L), "2026-11-29", "Monthly save", rawUuid, 5L));
        assertFalse(replayed.created());
        assertEquals(88L, replayed.contribution().contributionId());

        // Same UUID + conflicting payload or goal -> 409 Conflict
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service.createForSubject("101", 10L, new CreateSavingsContributionRequest(
                        BigDecimal.valueOf(600_000L), "2026-11-29", "Monthly save", rawUuid, 5L)))
                .getStatusCode());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service.createForSubject("101", 11L, new CreateSavingsContributionRequest(
                        BigDecimal.valueOf(500_000L), "2026-11-29", "Monthly save", rawUuid, 5L)))
                .getStatusCode());

        // Retry of previously soft-deleted UUID -> 409 Conflict (never silently recreated)
        var deletedRow = new SavingsContributionRow(
                88L, 101L, 10L, rawUuid, 500_000L, date, "Monthly save", 5L, NOW, NOW, NOW);
        when(repository.findByUserIdAndClientUuid(101L, rawUuid)).thenReturn(Optional.of(deletedRow));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service.createForSubject("101", 10L, new CreateSavingsContributionRequest(
                        BigDecimal.valueOf(500_000L), "2026-11-29", "Monthly save", rawUuid, 5L)))
                .getStatusCode());

        // Archived goal rejects new contribution (409)
        String uuid2 = "22222222-2222-4333-8444-555555555555";
        when(repository.findByUserIdAndClientUuid(101L, uuid2)).thenReturn(Optional.empty());
        when(repository.findGoalForUpdate(12L)).thenReturn(Optional.of(new GoalOwnerRow(12L, 101L, 0L, false)));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service.createForSubject("101", 12L, new CreateSavingsContributionRequest(
                        BigDecimal.TEN, "2026-11-29", null, uuid2, null))).getStatusCode());

        // Archived wallet rejects new contribution (409)
        when(repository.findWalletForUpdate(99L)).thenReturn(Optional.of(new WalletOwnerRow(99L, 101L, false)));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service.createForSubject("101", 10L, new CreateSavingsContributionRequest(
                        BigDecimal.TEN, "2026-11-29", null, uuid2, 99L))).getStatusCode());

        // Overflow rejected on write (409)
        when(repository.sumActiveContributionsForGoal(10L, 101L)).thenReturn(BigDecimal.valueOf(Long.MAX_VALUE));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service.createForSubject("101", 10L, new CreateSavingsContributionRequest(
                        BigDecimal.TEN, "2026-11-29", null, null, null))).getStatusCode());

        // DB DuplicateKeyException fallback -> 409
        when(repository.sumActiveContributionsForGoal(10L, 101L)).thenReturn(BigDecimal.ZERO);
        when(repository.insertContribution(eq(101L), eq(10L), eq(uuid2), anyLong(), any(), any(), any()))
                .thenThrow(new DuplicateKeyException("uq_sc_user_client_uuid"));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service.createForSubject("101", 10L, new CreateSavingsContributionRequest(
                        BigDecimal.TEN, "2026-11-29", null, uuid2, null))).getStatusCode());
    }

    @Test
    void enforcesOwnershipAndHasNoWalletBalanceOrTransferOrTransactionDependencies() {
        when(repository.lockUser(101L)).thenReturn(true);
        when(repository.findGoalByIdAndUserId(99L, 101L)).thenReturn(Optional.empty());
        when(repository.findGoalForUpdate(99L)).thenReturn(Optional.of(new GoalOwnerRow(99L, 202L, 0L, true)));
        when(repository.findGoalForUpdate(10L)).thenReturn(Optional.of(new GoalOwnerRow(10L, 101L, 0L, true)));
        when(repository.findWalletForUpdate(77L)).thenReturn(Optional.of(new WalletOwnerRow(77L, 202L, true)));
        when(repository.findByIdForUpdate(55L)).thenReturn(Optional.of(new SavingsContributionRow(
                55L, 202L, 99L, null, 1000L, LocalDate.of(2026, 11, 29), null, null, NOW, NOW, null)));

        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.listForSubject("101", 99L)).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.getForSubject("101", 99L, 55L)).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.createForSubject("101", 99L,
                        new CreateSavingsContributionRequest(BigDecimal.TEN, "2026-11-29", null, null, null)))
                .getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.createForSubject("101", 10L,
                        new CreateSavingsContributionRequest(BigDecimal.TEN, "2026-11-29", null, null, 77L)))
                .getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.deleteForSubject("101", 10L, 55L)).getStatusCode());

        // Service constructor must strictly depend only on SavingsContributionRepository + AuthenticatedUserResolver
        var ctors = SavingsContributionService.class.getDeclaredConstructors();
        assertEquals(1, ctors.length);
        assertArrayEquals(
                new Class<?>[]{SavingsContributionRepository.class, AuthenticatedUserResolver.class},
                ctors[0].getParameterTypes());
    }
}
