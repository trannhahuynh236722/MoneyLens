package com.moneylens.backend.wallet.transfer;

import com.moneylens.backend.category.AuthenticatedUserResolver;
import com.moneylens.backend.wallet.balance.WalletBalanceRepository;
import com.moneylens.backend.wallet.balance.WalletBalanceRepository.WalletBalanceAggregateRow;
import com.moneylens.backend.wallet.transfer.WalletTransferRepository.WalletOwnerRow;
import com.moneylens.backend.wallet.transfer.WalletTransferRepository.WalletTransferRow;
import com.moneylens.backend.wallet.transfer.dto.CreateWalletTransferRequest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WalletTransferServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-28T14:00:00Z");
    private static final String UUID_1 = "11111111-1111-4111-8111-111111111111";

    private final WalletTransferRepository transferRepository = mock(WalletTransferRepository.class);
    private final WalletBalanceRepository balanceRepository = mock(WalletBalanceRepository.class);
    private final WalletTransferService service = new WalletTransferService(
            transferRepository, balanceRepository, new AuthenticatedUserResolver());

    @Test
    void rejectsInvalidSubjectsAndMalformedInputsBeforeLocking() {
        for (String badSubject : new String[]{null, "", "abc", "0", "-1"}) {
            var ex = assertThrows(ResponseStatusException.class, () -> service.createTransferForSubject(
                    badSubject, new CreateWalletTransferRequest(1L, 2L, BigDecimal.TEN, UUID_1, null)));
            assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        }

        List<CreateWalletTransferRequest> badRequests = List.of(
                new CreateWalletTransferRequest(null, 2L, BigDecimal.TEN, UUID_1, null),
                new CreateWalletTransferRequest(0L, 2L, BigDecimal.TEN, UUID_1, null),
                new CreateWalletTransferRequest(1L, -2L, BigDecimal.TEN, UUID_1, null),
                new CreateWalletTransferRequest(5L, 5L, BigDecimal.TEN, UUID_1, null),
                new CreateWalletTransferRequest(1L, 2L, null, UUID_1, null),
                new CreateWalletTransferRequest(1L, 2L, BigDecimal.ZERO, UUID_1, null),
                new CreateWalletTransferRequest(1L, 2L, new BigDecimal("-50"), UUID_1, null),
                new CreateWalletTransferRequest(1L, 2L, new BigDecimal("100.50"), UUID_1, null),
                new CreateWalletTransferRequest(1L, 2L, new BigDecimal("1000000000000000"), UUID_1, null),
                new CreateWalletTransferRequest(1L, 2L, BigDecimal.TEN, null, null),
                new CreateWalletTransferRequest(1L, 2L, BigDecimal.TEN, "not-a-uuid", null),
                new CreateWalletTransferRequest(1L, 2L, BigDecimal.TEN, UUID_1, "x".repeat(501))
        );
        for (CreateWalletTransferRequest req : badRequests) {
            var ex = assertThrows(ResponseStatusException.class,
                    () -> service.createTransferForSubject("101", req));
            assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        }

        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.getForSubject("101", 0L)).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.listForSubject("101", 0L)).getStatusCode());
        verifyNoInteractions(transferRepository, balanceRepository);
    }

    @Test
    void enforcesLockOrderAscendingWalletIdsAndExactTransferExecution() {
        when(transferRepository.lockUser(101L)).thenReturn(true);
        // Transfer from wallet 20 -> wallet 10 MUST lock wallet 10 BEFORE wallet 20!
        when(transferRepository.findWalletForUpdate(10L)).thenReturn(Optional.of(new WalletOwnerRow(10L, 101L, true)));
        when(transferRepository.findWalletForUpdate(20L)).thenReturn(Optional.of(new WalletOwnerRow(20L, 101L, true)));
        when(transferRepository.findByUserIdAndClientUuid(101L, UUID_1)).thenReturn(Optional.empty());
        when(balanceRepository.findWalletBalanceByIdAndUserId(20L, 101L)).thenReturn(Optional.of(
                new WalletBalanceAggregateRow(20L, "Source", "BANK", 50000L, true, true,
                        BigDecimal.ZERO, BigDecimal.ZERO, 0L, 0L, BigDecimal.ZERO, BigDecimal.ZERO)));
        when(balanceRepository.findWalletBalanceByIdAndUserId(10L, 101L)).thenReturn(Optional.of(
                new WalletBalanceAggregateRow(10L, "Dest", "CASH", 10000L, false, true,
                        BigDecimal.ZERO, BigDecimal.ZERO, 0L, 0L, BigDecimal.ZERO, BigDecimal.ZERO)));
        byte[] expectedHash = WalletTransferFingerprint.v1(101L, 20L, 10L, 50000L, "Exact funds");
        when(transferRepository.insertTransfer(eq(101L), eq(20L), eq(10L), eq(50000L), eq(UUID_1), any(), eq("Exact funds")))
                .thenReturn(99L);
        when(transferRepository.findByIdAndUserId(99L, 101L)).thenReturn(Optional.of(
                new WalletTransferRow(99L, 101L, 20L, 10L, 50000L, UUID_1, expectedHash, "Exact funds", NOW)));

        var result = service.createTransferForSubject("101",
                new CreateWalletTransferRequest(20L, 10L, new BigDecimal("50000.00"), UUID_1.toUpperCase(), "  Exact funds  "));

        assertTrue(result.created());
        assertEquals(99L, result.transfer().transferId());
        assertEquals(20L, result.transfer().fromWalletId());
        assertEquals(10L, result.transfer().toWalletId());
        assertEquals(50000L, result.transfer().amount());
        assertEquals(UUID_1, result.transfer().clientUuid());
        assertEquals("Exact funds", result.transfer().note());

        InOrder order = inOrder(transferRepository, balanceRepository);
        order.verify(transferRepository).lockUser(101L);
        order.verify(transferRepository).findWalletForUpdate(10L);
        order.verify(transferRepository).findWalletForUpdate(20L);
        order.verify(transferRepository).findByUserIdAndClientUuid(101L, UUID_1);
        order.verify(balanceRepository).findWalletBalanceByIdAndUserId(20L, 101L);
        order.verify(balanceRepository).findWalletBalanceByIdAndUserId(10L, 101L);
        order.verify(transferRepository).insertTransfer(eq(101L), eq(20L), eq(10L), eq(50000L), eq(UUID_1), any(), eq("Exact funds"));
    }

    @Test
    void rejectsMissingUserMissingOrForeignWalletAndArchivedWalletsWithoutInsert() {
        when(transferRepository.lockUser(101L)).thenReturn(false);
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ResponseStatusException.class, () ->
                service.createTransferForSubject("101",
                        new CreateWalletTransferRequest(1L, 2L, BigDecimal.TEN, UUID_1, null))).getStatusCode());

        when(transferRepository.lockUser(101L)).thenReturn(true);
        when(transferRepository.findWalletForUpdate(1L)).thenReturn(Optional.empty());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class, () ->
                service.createTransferForSubject("101",
                        new CreateWalletTransferRequest(1L, 2L, BigDecimal.TEN, UUID_1, null))).getStatusCode());

        when(transferRepository.findWalletForUpdate(1L)).thenReturn(Optional.of(new WalletOwnerRow(1L, 202L, true)));
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class, () ->
                service.createTransferForSubject("101",
                        new CreateWalletTransferRequest(1L, 2L, BigDecimal.TEN, UUID_1, null))).getStatusCode());

        // Archived source -> 409
        when(transferRepository.findWalletForUpdate(1L)).thenReturn(Optional.of(new WalletOwnerRow(1L, 101L, false)));
        when(transferRepository.findWalletForUpdate(2L)).thenReturn(Optional.of(new WalletOwnerRow(2L, 101L, true)));
        when(transferRepository.findByUserIdAndClientUuid(101L, UUID_1)).thenReturn(Optional.empty());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () ->
                service.createTransferForSubject("101",
                        new CreateWalletTransferRequest(1L, 2L, BigDecimal.TEN, UUID_1, null))).getStatusCode());

        // Archived destination -> 409
        when(transferRepository.findWalletForUpdate(1L)).thenReturn(Optional.of(new WalletOwnerRow(1L, 101L, true)));
        when(transferRepository.findWalletForUpdate(2L)).thenReturn(Optional.of(new WalletOwnerRow(2L, 101L, false)));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () ->
                service.createTransferForSubject("101",
                        new CreateWalletTransferRequest(1L, 2L, BigDecimal.TEN, UUID_1, null))).getStatusCode());

        verify(transferRepository, never()).insertTransfer(anyLong(), anyLong(), anyLong(), anyLong(), anyString(), any(), any());
    }

    @Test
    void rejectsInsufficientNegativeFractionalAndOverflowingBalancesWithoutInsert() {
        when(transferRepository.lockUser(101L)).thenReturn(true);
        when(transferRepository.findWalletForUpdate(1L)).thenReturn(Optional.of(new WalletOwnerRow(1L, 101L, true)));
        when(transferRepository.findWalletForUpdate(2L)).thenReturn(Optional.of(new WalletOwnerRow(2L, 101L, true)));
        when(transferRepository.findByUserIdAndClientUuid(101L, UUID_1)).thenReturn(Optional.empty());
        when(balanceRepository.findWalletBalanceByIdAndUserId(2L, 101L)).thenReturn(Optional.of(
                new WalletBalanceAggregateRow(2L, "Dest", "CASH", 10000L, false, true,
                        BigDecimal.ZERO, BigDecimal.ZERO, 0L, 0L, BigDecimal.ZERO, BigDecimal.ZERO)));

        // Insufficient funds (50000 < 60000)
        when(balanceRepository.findWalletBalanceByIdAndUserId(1L, 101L)).thenReturn(Optional.of(
                new WalletBalanceAggregateRow(1L, "Src", "CASH", 50000L, true, true,
                        BigDecimal.ZERO, BigDecimal.ZERO, 0L, 0L, BigDecimal.ZERO, BigDecimal.ZERO)));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () ->
                service.createTransferForSubject("101",
                        new CreateWalletTransferRequest(1L, 2L, new BigDecimal("60000"), UUID_1, null))).getStatusCode());

        // Negative existing source balance (-20000)
        when(balanceRepository.findWalletBalanceByIdAndUserId(1L, 101L)).thenReturn(Optional.of(
                new WalletBalanceAggregateRow(1L, "Src", "CASH", 0L, true, true,
                        BigDecimal.ZERO, new BigDecimal("20000.00"), 0L, 1L, BigDecimal.ZERO, BigDecimal.ZERO)));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () ->
                service.createTransferForSubject("101",
                        new CreateWalletTransferRequest(1L, 2L, BigDecimal.ONE, UUID_1, null))).getStatusCode());

        // Fractional source balance
        when(balanceRepository.findWalletBalanceByIdAndUserId(1L, 101L)).thenReturn(Optional.of(
                new WalletBalanceAggregateRow(1L, "Src", "CASH", 100000L, true, true,
                        new BigDecimal("100.50"), BigDecimal.ZERO, 1L, 1L, BigDecimal.ZERO, BigDecimal.ZERO)));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () ->
                service.createTransferForSubject("101",
                        new CreateWalletTransferRequest(1L, 2L, BigDecimal.TEN, UUID_1, null))).getStatusCode());

        // Overflowing source balance
        when(balanceRepository.findWalletBalanceByIdAndUserId(1L, 101L)).thenReturn(Optional.of(
                new WalletBalanceAggregateRow(1L, "Src", "CASH", 100L, true, true,
                        BigDecimal.valueOf(Long.MAX_VALUE), BigDecimal.ZERO, 0L, 1L, BigDecimal.ZERO, BigDecimal.ZERO)));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () ->
                service.createTransferForSubject("101",
                        new CreateWalletTransferRequest(1L, 2L, BigDecimal.TEN, UUID_1, null))).getStatusCode());

        // Destination balance overflow upon adding transfer amount
        when(balanceRepository.findWalletBalanceByIdAndUserId(1L, 101L)).thenReturn(Optional.of(
                new WalletBalanceAggregateRow(1L, "Src", "CASH", 1000L, true, true,
                        BigDecimal.ZERO, BigDecimal.ZERO, 0L, 0L, BigDecimal.ZERO, BigDecimal.ZERO)));
        when(balanceRepository.findWalletBalanceByIdAndUserId(2L, 101L)).thenReturn(Optional.of(
                new WalletBalanceAggregateRow(2L, "Dest", "BANK", Long.MAX_VALUE - 5L, false, true,
                        BigDecimal.ZERO, BigDecimal.ZERO, 0L, 0L, BigDecimal.ZERO, BigDecimal.ZERO)));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () ->
                service.createTransferForSubject("101",
                        new CreateWalletTransferRequest(1L, 2L, BigDecimal.TEN, UUID_1, null))).getStatusCode());

        verify(transferRepository, never()).insertTransfer(anyLong(), anyLong(), anyLong(), anyLong(), anyString(), any(), any());
    }

    @Test
    void idempotentReplaySucceedsEvenIfBalanceIsZeroOrArchivedAndMismatchThrowsConflict() {
        when(transferRepository.lockUser(101L)).thenReturn(true);
        when(transferRepository.findWalletForUpdate(1L)).thenReturn(Optional.of(new WalletOwnerRow(1L, 101L, false)));
        when(transferRepository.findWalletForUpdate(2L)).thenReturn(Optional.of(new WalletOwnerRow(2L, 101L, true)));
        byte[] hash = WalletTransferFingerprint.v1(101L, 1L, 2L, 50000L, "Note");
        when(transferRepository.findByUserIdAndClientUuid(101L, UUID_1)).thenReturn(Optional.of(
                new WalletTransferRow(77L, 101L, 1L, 2L, 50000L, UUID_1, hash, "Note", NOW)));

        var replay = service.createTransferForSubject("101",
                new CreateWalletTransferRequest(1L, 2L, new BigDecimal("50000"), UUID_1, "Note"));
        assertFalse(replay.created());
        assertEquals(77L, replay.transfer().transferId());
        verifyNoInteractions(balanceRepository);
        verify(transferRepository, never()).insertTransfer(anyLong(), anyLong(), anyLong(), anyLong(), anyString(), any(), any());

        // Different payload with same UUID -> 409 Conflict
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () ->
                service.createTransferForSubject("101",
                        new CreateWalletTransferRequest(1L, 2L, new BigDecimal("50001"), UUID_1, "Note"))).getStatusCode());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () ->
                service.createTransferForSubject("101",
                        new CreateWalletTransferRequest(1L, 2L, new BigDecimal("50000"), UUID_1, "Other"))).getStatusCode());
    }

    @Test
    void mapsDuplicateKeyExceptionOnInsertToConflictAndListsOwnedTransfers() {
        when(transferRepository.lockUser(101L)).thenReturn(true);
        when(transferRepository.findWalletForUpdate(1L)).thenReturn(Optional.of(new WalletOwnerRow(1L, 101L, true)));
        when(transferRepository.findWalletForUpdate(2L)).thenReturn(Optional.of(new WalletOwnerRow(2L, 101L, true)));
        when(transferRepository.findByUserIdAndClientUuid(101L, UUID_1)).thenReturn(Optional.empty());
        when(balanceRepository.findWalletBalanceByIdAndUserId(1L, 101L)).thenReturn(Optional.of(
                new WalletBalanceAggregateRow(1L, "Src", "CASH", 1000L, true, true,
                        BigDecimal.ZERO, BigDecimal.ZERO, 0L, 0L, BigDecimal.ZERO, BigDecimal.ZERO)));
        when(balanceRepository.findWalletBalanceByIdAndUserId(2L, 101L)).thenReturn(Optional.of(
                new WalletBalanceAggregateRow(2L, "Dest", "CASH", 1000L, false, true,
                        BigDecimal.ZERO, BigDecimal.ZERO, 0L, 0L, BigDecimal.ZERO, BigDecimal.ZERO)));
        when(transferRepository.insertTransfer(anyLong(), anyLong(), anyLong(), anyLong(), anyString(), any(), any()))
                .thenThrow(new DuplicateKeyException("uq_wallet_transfers_user_uuid"));

        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () ->
                service.createTransferForSubject("101",
                        new CreateWalletTransferRequest(1L, 2L, BigDecimal.TEN, UUID_1, null))).getStatusCode());

        // History listing with and without walletId filter
        when(transferRepository.walletExistsForUser(99L, 101L)).thenReturn(false);
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.listForSubject("101", 99L)).getStatusCode());

        when(transferRepository.walletExistsForUser(1L, 101L)).thenReturn(true);
        when(transferRepository.findByUserIdAndWalletId(101L, 1L)).thenReturn(List.of(
                new WalletTransferRow(5L, 101L, 1L, 2L, 500L, UUID.randomUUID().toString(), new byte[32], null, NOW)));
        assertEquals(1, service.listForSubject("101", 1L).size());
    }
}
