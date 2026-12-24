package com.moneylens.backend.wallet.assignment;

import com.moneylens.backend.category.AuthenticatedUserResolver;
import com.moneylens.backend.wallet.assignment.TransactionWalletRepository.ExistingAssignmentRow;
import com.moneylens.backend.wallet.assignment.TransactionWalletRepository.TransactionOwnerRow;
import com.moneylens.backend.wallet.assignment.TransactionWalletRepository.TransactionWalletView;
import com.moneylens.backend.wallet.assignment.TransactionWalletRepository.WalletOwnerRow;
import com.moneylens.backend.wallet.assignment.dto.AssignTransactionWalletRequest;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TransactionWalletServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-28T12:00:00Z");

    private final TransactionWalletRepository repository = mock(TransactionWalletRepository.class);
    private final TransactionWalletService service = new TransactionWalletService(repository, new AuthenticatedUserResolver());

    @Test
    void rejectsInvalidSubjectAndInvalidRequestIdsBeforeDbMutation() {
        for (String badSubject : new String[] { null, "", "abc", "0", "-5" }) {
            assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ResponseStatusException.class,
                    () -> service.getForSubject(badSubject, 10L)).getStatusCode());
        }
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.getForSubject("101", 0L)).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                () -> service.assignForSubject("101", 10L, new AssignTransactionWalletRequest(0L))).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.assignForSubject("101", -1L, new AssignTransactionWalletRequest(1L))).getStatusCode());
        verifyNoInteractions(repository);
    }

    @Test
    void assignRepeatReassignAndUnassignRespectOwnershipAndLockOrder() {
        when(repository.lockUser(101L)).thenReturn(true);
        when(repository.findWalletForUpdate(1L)).thenReturn(Optional.of(new WalletOwnerRow(1L, 101L, "Cash", "CASH", true)));
        when(repository.findWalletForUpdate(2L)).thenReturn(Optional.of(new WalletOwnerRow(2L, 101L, "Bank", "BANK", true)));
        when(repository.findTransactionForUpdate(50L)).thenReturn(Optional.of(new TransactionOwnerRow(50L, 101L, false)));

        // Initial assignment
        when(repository.findAssignment(50L)).thenReturn(Optional.empty());
        when(repository.insertAssignment(50L, 1L, 101L)).thenReturn(1);
        when(repository.findActiveTransactionWalletView(50L, 101L)).thenReturn(Optional.of(
                new TransactionWalletView(50L, 1L, "Cash", "CASH", true, NOW, NOW)));

        var first = service.assignForSubject("101", 50L, new AssignTransactionWalletRequest(1L));
        assertTrue(first.assigned());
        assertEquals(1L, first.walletId());

        // Same-wallet repeat -> no redundant insert/update
        when(repository.findAssignment(50L)).thenReturn(Optional.of(new ExistingAssignmentRow(50L, 1L, 101L)));
        var repeat = service.assignForSubject("101", 50L, new AssignTransactionWalletRequest(1L));
        assertEquals(1L, repeat.walletId());
        verify(repository, times(1)).insertAssignment(50L, 1L, 101L);
        verify(repository, never()).updateAssignment(50L, 1L, 101L);

        // Reassign to wallet 2
        when(repository.updateAssignment(50L, 2L, 101L)).thenReturn(1);
        when(repository.findActiveTransactionWalletView(50L, 101L)).thenReturn(Optional.of(
                new TransactionWalletView(50L, 2L, "Bank", "BANK", true, NOW, NOW)));
        var reassigned = service.assignForSubject("101", 50L, new AssignTransactionWalletRequest(2L));
        assertEquals(2L, reassigned.walletId());
        verify(repository).updateAssignment(50L, 2L, 101L);

        // Unassign (only deletes when assigned; idempotent repeat avoids gap-locking DELETE on empty row)
        when(repository.findAssignment(50L)).thenReturn(
                Optional.of(new ExistingAssignmentRow(50L, 2L, 101L)),
                Optional.empty()
        );
        when(repository.deleteAssignment(50L, 101L)).thenReturn(1);
        service.unassignForSubject("101", 50L);
        service.unassignForSubject("101", 50L);
        verify(repository, times(1)).deleteAssignment(50L, 101L);
    }

    @Test
    void archivedWalletRejectsNewAssignmentButPreservesExistingAndSameRepeat() {
        when(repository.lockUser(101L)).thenReturn(true);
        when(repository.findWalletForUpdate(3L)).thenReturn(Optional.of(new WalletOwnerRow(3L, 101L, "Old", "CASH", false)));
        when(repository.findTransactionForUpdate(50L)).thenReturn(Optional.of(new TransactionOwnerRow(50L, 101L, false)));

        // Unassigned tx cannot be assigned to archived wallet -> 409
        when(repository.findAssignment(50L)).thenReturn(Optional.empty());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service.assignForSubject("101", 50L, new AssignTransactionWalletRequest(3L))).getStatusCode());

        // Existing assignment to archived wallet 3 allows reading & same-wallet repeat
        when(repository.findAssignment(50L)).thenReturn(Optional.of(new ExistingAssignmentRow(50L, 3L, 101L)));
        when(repository.findActiveTransactionWalletView(50L, 101L)).thenReturn(Optional.of(
                new TransactionWalletView(50L, 3L, "Old", "CASH", false, NOW, NOW)));

        var kept = service.assignForSubject("101", 50L, new AssignTransactionWalletRequest(3L));
        assertTrue(kept.assigned());
        assertFalse(kept.walletActive());
        assertTrue(kept.walletArchived());
    }

    @Test
    void softDeletedMissingAndCrossUserRecordsReturn404() {
        when(repository.lockUser(101L)).thenReturn(true);
        when(repository.findWalletForUpdate(1L)).thenReturn(Optional.of(new WalletOwnerRow(1L, 101L, "Cash", "CASH", true)));
        when(repository.findWalletForUpdate(99L)).thenReturn(Optional.of(new WalletOwnerRow(99L, 202L, "Other", "CASH", true)));
        when(repository.findWalletForUpdate(404L)).thenReturn(Optional.empty());

        // Missing or foreign wallet -> 404
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.assignForSubject("101", 50L, new AssignTransactionWalletRequest(404L))).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.assignForSubject("101", 50L, new AssignTransactionWalletRequest(99L))).getStatusCode());

        // Soft-deleted or foreign or missing transaction -> 404
        when(repository.findTransactionForUpdate(51L)).thenReturn(Optional.of(new TransactionOwnerRow(51L, 101L, true)));
        when(repository.findTransactionForUpdate(52L)).thenReturn(Optional.of(new TransactionOwnerRow(52L, 202L, false)));
        when(repository.findTransactionForUpdate(53L)).thenReturn(Optional.empty());

        for (long txId : new long[] { 51L, 52L, 53L }) {
            assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                    () -> service.assignForSubject("101", txId, new AssignTransactionWalletRequest(1L))).getStatusCode());
            assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                    () -> service.unassignForSubject("101", txId)).getStatusCode());
        }
        verify(repository, never()).insertAssignment(anyLong(), anyLong(), anyLong());
        verify(repository, never()).deleteAssignment(anyLong(), anyLong());
    }
}
