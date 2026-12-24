package com.moneylens.backend.wallet;

import com.moneylens.backend.category.AuthenticatedUserResolver;
import com.moneylens.backend.wallet.WalletRepository.WalletRow;
import com.moneylens.backend.wallet.dto.ArchiveWalletRequest;
import com.moneylens.backend.wallet.dto.CreateWalletRequest;
import com.moneylens.backend.wallet.dto.UpdateWalletRequest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WalletServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-28T12:00:00Z");

    private final WalletRepository repository = mock(WalletRepository.class);
    private final WalletService service = new WalletService(repository, new AuthenticatedUserResolver());

    @Test
    void rejectsInvalidSubjectBeforeRepository() {
        for (String badSubject : new String[] { null, "", "abc", "0", "-1", "9223372036854775808" }) {
            var ex = assertThrows(ResponseStatusException.class,
                    () -> service.listForSubject(badSubject, true));
            assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        }
        verifyNoInteractions(repository);
    }

    @Test
    void createsCashBankAndEwalletWalletsWithIntegerVndLimits() {
        when(repository.lockUser(101L)).thenReturn(true);
        when(repository.findUserWallets(101L)).thenReturn(List.of());

        when(repository.insertWallet(101L, null, "Cash", "CASH", 0L, "wallet", false)).thenReturn(1L);
        when(repository.findByIdAndUserId(1L, 101L)).thenReturn(Optional.of(
                new WalletRow(1L, 101L, null, "Cash", "CASH", 0L, "wallet", false, true, NOW, NOW)));

        when(repository.insertWallet(101L, null, "VCB", "BANK", 999_999_999_999_999L, "bag", true)).thenReturn(2L);
        when(repository.findByIdAndUserId(2L, 101L)).thenReturn(Optional.of(
                new WalletRow(2L, 101L, null, "VCB", "BANK", 999_999_999_999_999L, "bag", true, true, NOW, NOW)));

        when(repository.insertWallet(101L, "11111111-1111-4111-8111-111111111111", "MoMo", "EWALLET", 500000L, "wallet", false))
                .thenReturn(3L);
        when(repository.findByIdAndUserId(3L, 101L)).thenReturn(Optional.of(
                new WalletRow(3L, 101L, "11111111-1111-4111-8111-111111111111", "MoMo", "EWALLET", 500000L, "wallet", false, true, NOW, NOW)));

        var cash = service.createForSubject("101", new CreateWalletRequest("  Cash ", "CASH", BigDecimal.ZERO, null, false, null));
        assertTrue(cash.created());
        assertEquals("CASH", cash.wallet().kind());
        assertEquals("wallet", cash.wallet().iconKey());

        when(repository.findUserWallets(101L)).thenReturn(List.of(
                new WalletRow(1L, 101L, null, "Cash", "CASH", 0L, "wallet", true, true, NOW, NOW)));
        var bank = service.createForSubject("101", new CreateWalletRequest("VCB", "BANK", BigDecimal.valueOf(999_999_999_999_999L), " bag ", true, null));
        assertTrue(bank.created());
        assertTrue(bank.wallet().defaultWallet());
        assertEquals(999_999_999_999_999L, bank.wallet().openingBalance());
        verify(repository).clearDefaultWallet(101L);

        when(repository.findUserWallets(101L)).thenReturn(List.of());
        var ewallet = service.createForSubject("101", new CreateWalletRequest(
                "MoMo", "EWALLET", BigDecimal.valueOf(500000L), null, false, "11111111-1111-4111-8111-111111111111"));
        assertTrue(ewallet.created());
        assertEquals("EWALLET", ewallet.wallet().kind());
        assertEquals("11111111-1111-4111-8111-111111111111", ewallet.wallet().clientUuid());
    }

    @Test
    void rejectsInvalidNamesKindsBalancesAndClientUuid() {
        List<CreateWalletRequest> invalid = List.of(
                new CreateWalletRequest("   ", "CASH", BigDecimal.ZERO, null, false, null),
                new CreateWalletRequest("a".repeat(51), "CASH", BigDecimal.ZERO, null, false, null),
                new CreateWalletRequest("Valid", "CRYPTO", BigDecimal.ZERO, null, false, null),
                new CreateWalletRequest("Valid", null, BigDecimal.ZERO, null, false, null),
                new CreateWalletRequest("Valid", "CASH", null, null, false, null),
                new CreateWalletRequest("Valid", "CASH", BigDecimal.valueOf(-1), null, false, null),
                new CreateWalletRequest("Valid", "CASH", new BigDecimal("1000000000000000"), null, false, null),
                new CreateWalletRequest("Valid", "CASH", new BigDecimal("100.5"), null, false, null),
                new CreateWalletRequest("Valid", "CASH", new BigDecimal("100.01"), null, false, null),
                new CreateWalletRequest("Valid", "CASH", BigDecimal.TEN, "   ", false, null),
                new CreateWalletRequest("Valid", "CASH", BigDecimal.TEN, "a".repeat(81), false, null),
                new CreateWalletRequest("Valid", "CASH", BigDecimal.TEN, null, false, "not-a-uuid"),
                new CreateWalletRequest("Valid", "CASH", BigDecimal.TEN, null, false, "1-2-3-4-5")
        );
        for (var req : invalid) {
            var ex = assertThrows(ResponseStatusException.class, () -> service.createForSubject("101", req));
            assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        }
        verifyNoInteractions(repository);
    }

    @Test
    void rejectsDuplicateNameCaseInsensitiveAndDbDuplicateKey() {
        when(repository.lockUser(101L)).thenReturn(true);
        when(repository.findUserWallets(101L)).thenReturn(List.of(
                new WalletRow(1L, 101L, null, "Tiền mặt", "CASH", 1000L, "wallet", false, true, NOW, NOW)));

        var ex = assertThrows(ResponseStatusException.class, () -> service.createForSubject("101",
                new CreateWalletRequest("tiền mặt", "BANK", BigDecimal.ZERO, null, false, null)));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());

        when(repository.findUserWallets(101L)).thenReturn(List.of());
        when(repository.insertWallet(anyLong(), any(), any(), any(), anyLong(), any(), anyBoolean()))
                .thenThrow(new DuplicateKeyException("uq_wallets_user_name"));
        var dbEx = assertThrows(ResponseStatusException.class, () -> service.createForSubject("101",
                new CreateWalletRequest("Cafe", "CASH", BigDecimal.ZERO, null, false, null)));
        assertEquals(HttpStatus.CONFLICT, dbEx.getStatusCode());
    }

    @Test
    void clientUuidRetryReplaysMatchingPayloadAndRejectsMismatchedPayload() {
        String uuid = "11111111-1111-4111-8111-111111111111";
        when(repository.lockUser(101L)).thenReturn(true);
        when(repository.findByUserIdAndClientUuid(101L, uuid)).thenReturn(Optional.of(
                new WalletRow(5L, 101L, uuid, "Cash", "CASH", 100000L, "wallet", false, true, NOW, NOW)));

        var replay = service.createForSubject("101", new CreateWalletRequest(
                "  Cash ", "CASH", BigDecimal.valueOf(100000L), null, false, "11111111-1111-4111-8111-111111111111"));
        assertFalse(replay.created());
        assertEquals(5L, replay.wallet().walletId());
        verify(repository, never()).insertWallet(anyLong(), any(), any(), any(), anyLong(), any(), anyBoolean());

        var mismatch = assertThrows(ResponseStatusException.class, () -> service.createForSubject("101",
                new CreateWalletRequest("Different", "CASH", BigDecimal.valueOf(100000L), null, false, uuid)));
        assertEquals(HttpStatus.CONFLICT, mismatch.getStatusCode());
    }

    @Test
    void archiveClearsDefaultAndPreventsDefaultSelectionWhileArchived() {
        when(repository.lockUser(101L)).thenReturn(true);
        var defaultRow = new WalletRow(1L, 101L, null, "Cash", "CASH", 1000L, "wallet", true, true, NOW, NOW);
        when(repository.findUserWallets(101L)).thenReturn(List.of(defaultRow));
        when(repository.findByIdForUpdate(1L)).thenReturn(Optional.of(defaultRow));
        when(repository.updateArchiveState(1L, 101L, false, false)).thenReturn(1);
        when(repository.findByIdAndUserId(1L, 101L)).thenReturn(Optional.of(
                new WalletRow(1L, 101L, null, "Cash", "CASH", 1000L, "wallet", false, false, NOW, NOW)));

        var archived = service.archiveForSubject("101", 1L, new ArchiveWalletRequest(true));
        assertTrue(archived.archived());
        assertFalse(archived.active());
        assertFalse(archived.defaultWallet());

        var archivedRow = new WalletRow(1L, 101L, null, "Cash", "CASH", 1000L, "wallet", false, false, NOW, NOW);
        when(repository.findByIdForUpdate(1L)).thenReturn(Optional.of(archivedRow));

        var defaultArchivedEx = assertThrows(ResponseStatusException.class,
                () -> service.setDefaultForSubject("101", 1L));
        assertEquals(HttpStatus.CONFLICT, defaultArchivedEx.getStatusCode());

        var updateDefaultArchivedEx = assertThrows(ResponseStatusException.class,
                () -> service.updateForSubject("101", 1L,
                        new UpdateWalletRequest("Cash", "CASH", BigDecimal.valueOf(1000L), "wallet", true)));
        assertEquals(HttpStatus.CONFLICT, updateDefaultArchivedEx.getStatusCode());
    }

    @Test
    void setDefaultAndOwnershipChecksWorkProperly() {
        when(repository.lockUser(101L)).thenReturn(true);
        var foreign = new WalletRow(9L, 202L, null, "Foreign", "BANK", 0L, "wallet", false, true, NOW, NOW);
        when(repository.findByIdForUpdate(9L)).thenReturn(Optional.of(foreign));

        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.setDefaultForSubject("101", 9L)).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.getForSubject("101", 0L)).getStatusCode());

        var previousDefault = new WalletRow(1L, 101L, null, "Cash", "CASH", 1000L, "wallet", true, true, NOW, NOW);
        var own = new WalletRow(2L, 101L, null, "Bank", "BANK", 500000L, "wallet", false, true, NOW, NOW);
        when(repository.findUserWallets(101L)).thenReturn(List.of(previousDefault, own));
        when(repository.findByIdForUpdate(2L)).thenReturn(Optional.of(own));
        when(repository.setDefaultWallet(2L, 101L, true)).thenReturn(1);
        when(repository.findByIdAndUserId(2L, 101L)).thenReturn(Optional.of(
                new WalletRow(2L, 101L, null, "Bank", "BANK", 500000L, "wallet", true, true, NOW, NOW)));

        var switched = service.setDefaultForSubject("101", 2L);
        assertTrue(switched.defaultWallet());
        verify(repository).clearDefaultWalletExcept(101L, 2L);
        verify(repository).setDefaultWallet(2L, 101L, true);
    }
}
