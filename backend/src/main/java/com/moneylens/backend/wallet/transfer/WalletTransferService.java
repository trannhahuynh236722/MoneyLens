package com.moneylens.backend.wallet.transfer;

import com.moneylens.backend.category.AuthenticatedUserResolver;
import com.moneylens.backend.wallet.balance.WalletBalanceRepository;
import com.moneylens.backend.wallet.balance.WalletBalanceService;
import com.moneylens.backend.wallet.balance.dto.WalletBalanceCalculationStatus;
import com.moneylens.backend.wallet.balance.dto.WalletBalanceResponse;
import com.moneylens.backend.wallet.transfer.WalletTransferRepository.WalletOwnerRow;
import com.moneylens.backend.wallet.transfer.WalletTransferRepository.WalletTransferRow;
import com.moneylens.backend.wallet.transfer.dto.CreateWalletTransferRequest;
import com.moneylens.backend.wallet.transfer.dto.WalletTransferResponse;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class WalletTransferService {

    static final long MAX_TRANSFER_VND = 999_999_999_999_999L;
    private static final BigDecimal MAX_TRANSFER_DECIMAL = BigDecimal.valueOf(MAX_TRANSFER_VND);
    private static final BigDecimal LONG_MAX_DECIMAL = BigDecimal.valueOf(Long.MAX_VALUE);
    private static final Pattern CANONICAL_UUID = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
    );

    private final WalletTransferRepository transferRepository;
    private final WalletBalanceRepository walletBalanceRepository;
    private final AuthenticatedUserResolver userResolver;

    public WalletTransferService(
            WalletTransferRepository transferRepository,
            WalletBalanceRepository walletBalanceRepository,
            AuthenticatedUserResolver userResolver
    ) {
        this.transferRepository = transferRepository;
        this.walletBalanceRepository = walletBalanceRepository;
        this.userResolver = userResolver;
    }

    public record CreateWalletTransferResult(WalletTransferResponse transfer, boolean created) {}

    public List<WalletTransferResponse> listForSubject(String subject, Long walletId) {
        long userId = userResolver.resolveUserId(subject);
        if (walletId == null) {
            return transferRepository.findByUserId(userId)
                    .stream()
                    .map(WalletTransferService::toResponse)
                    .toList();
        }
        if (walletId <= 0 || !transferRepository.walletExistsForUser(walletId, userId)) {
            throw notFound("Wallet not found");
        }
        return transferRepository.findByUserIdAndWalletId(userId, walletId)
                .stream()
                .map(WalletTransferService::toResponse)
                .toList();
    }

    public WalletTransferResponse getForSubject(String subject, long transferId) {
        long userId = userResolver.resolveUserId(subject);
        if (transferId <= 0) {
            throw notFound("Transfer not found");
        }
        return transferRepository.findByIdAndUserId(transferId, userId)
                .map(WalletTransferService::toResponse)
                .orElseThrow(() -> notFound("Transfer not found"));
    }

    /**
     * Enforces MVP-05D3Q global lock order:
     * 1. users(user_id) FOR UPDATE [X] (serializes per-user wallet/category/assignment/transfer writers and blocks TransactionService S locks)
     * 2. wallets(MIN(from, to)) FOR UPDATE [X] -> wallets(MAX(from, to)) FOR UPDATE [X] (prevents opposite-direction deadlocks)
     * 3. Non-locking idempotency read on wallet_transfers (avoids InnoDB gap-lock deadlocks across users)
     * 4. Consistent balance read taken AFTER holding user & wallet X locks (eliminates stale balance reads & concurrent overspending)
     */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public CreateWalletTransferResult createTransferForSubject(String subject, CreateWalletTransferRequest request) {
        long userId = userResolver.resolveUserId(subject);
        if (request == null) {
            throw badRequest("Transfer request is required");
        }
        long fromWalletId = normalizeWalletId(request.fromWalletId(), "fromWalletId");
        long toWalletId = normalizeWalletId(request.toWalletId(), "toWalletId");
        if (fromWalletId == toWalletId) {
            throw badRequest("Source and destination wallets must be different");
        }
        long amount = normalizeAmount(request.amount());
        String clientUuid = normalizeClientUuid(request.clientUuid());
        String note = normalizeNote(request.note());
        byte[] requestHash = WalletTransferFingerprint.v1(userId, fromWalletId, toWalletId, amount, note);

        if (!transferRepository.lockUser(userId)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
        }

        long firstWalletId = Math.min(fromWalletId, toWalletId);
        long secondWalletId = Math.max(fromWalletId, toWalletId);

        WalletOwnerRow firstWallet = transferRepository.findWalletForUpdate(firstWalletId)
                .orElseThrow(() -> notFound("Wallet not found"));
        if (firstWallet.userId() != userId) {
            throw notFound("Wallet not found");
        }

        WalletOwnerRow secondWallet = transferRepository.findWalletForUpdate(secondWalletId)
                .orElseThrow(() -> notFound("Wallet not found"));
        if (secondWallet.userId() != userId) {
            throw notFound("Wallet not found");
        }

        WalletOwnerRow sourceWallet = fromWalletId == firstWalletId ? firstWallet : secondWallet;
        WalletOwnerRow destinationWallet = toWalletId == firstWalletId ? firstWallet : secondWallet;

        // Check idempotency BEFORE active/funds validation so exact-balance retries replay cleanly.
        var existingByUuid = transferRepository.findByUserIdAndClientUuid(userId, clientUuid);
        if (existingByUuid.isPresent()) {
            WalletTransferRow existing = existingByUuid.get();
            if (!matchesExistingTransfer(existing, fromWalletId, toWalletId, amount, note, requestHash)) {
                throw conflict("Transfer clientUuid already exists with different payload");
            }
            return new CreateWalletTransferResult(toResponse(existing), false);
        }

        if (!sourceWallet.active()) {
            throw conflict("Archived source wallet cannot be used in a transfer");
        }
        if (!destinationWallet.active()) {
            throw conflict("Archived destination wallet cannot be used in a transfer");
        }

        WalletBalanceResponse sourceBalance = walletBalanceRepository
                .findWalletBalanceByIdAndUserId(fromWalletId, userId)
                .map(WalletBalanceService::toWalletBalanceResponse)
                .orElseThrow(() -> notFound("Wallet not found"));
        validateAvailableBalance(sourceBalance, "Source");

        WalletBalanceResponse destinationBalance = walletBalanceRepository
                .findWalletBalanceByIdAndUserId(toWalletId, userId)
                .map(WalletBalanceService::toWalletBalanceResponse)
                .orElseThrow(() -> notFound("Wallet not found"));
        validateAvailableBalance(destinationBalance, "Destination");

        if (sourceBalance.currentBalance() < amount) {
            throw conflict("Insufficient balance in source wallet");
        }
        if (BigDecimal.valueOf(destinationBalance.currentBalance())
                .add(BigDecimal.valueOf(amount))
                .compareTo(LONG_MAX_DECIMAL) > 0) {
            throw conflict("Transfer would overflow destination wallet balance");
        }

        final long transferId;
        try {
            transferId = transferRepository.insertTransfer(
                    userId, fromWalletId, toWalletId, amount, clientUuid, requestHash, note
            );
        } catch (DataIntegrityViolationException ex) {
            throw conflict("Transfer violates uniqueness or integrity constraints");
        }

        WalletTransferResponse created = transferRepository.findByIdAndUserId(transferId, userId)
                .map(WalletTransferService::toResponse)
                .orElseThrow(() -> new IllegalStateException("Created transfer could not be read back"));
        return new CreateWalletTransferResult(created, true);
    }

    private static void validateAvailableBalance(WalletBalanceResponse balance, String label) {
        if (balance.calculationStatus() == WalletBalanceCalculationStatus.UNAVAILABLE_FRACTIONAL_AMOUNT) {
            throw conflict(label + " wallet balance is unavailable due to fractional VND amounts");
        }
        if (balance.calculationStatus() == WalletBalanceCalculationStatus.UNAVAILABLE_OVERFLOW
                || balance.currentBalance() == null) {
            throw conflict(label + " wallet balance is unavailable due to numeric overflow");
        }
    }

    private static boolean matchesExistingTransfer(
            WalletTransferRow existing,
            long fromWalletId,
            long toWalletId,
            long amount,
            String note,
            byte[] requestHash
    ) {
        return existing.fromWalletId() == fromWalletId
                && existing.toWalletId() == toWalletId
                && existing.amount() == amount
                && Objects.equals(existing.note(), note)
                && existing.requestHash() != null
                && MessageDigest.isEqual(existing.requestHash(), requestHash);
    }

    static WalletTransferResponse toResponse(WalletTransferRow row) {
        return new WalletTransferResponse(
                row.transferId(),
                row.fromWalletId(),
                row.toWalletId(),
                row.amount(),
                row.clientUuid(),
                row.note(),
                row.createdAt()
        );
    }

    private static long normalizeWalletId(Long walletId, String fieldName) {
        if (walletId == null || walletId <= 0) {
            throw badRequest("Valid " + fieldName + " is required");
        }
        return walletId;
    }

    private static long normalizeAmount(BigDecimal amount) {
        if (amount == null) {
            throw badRequest("Transfer amount is required");
        }
        if (amount.stripTrailingZeros().scale() > 0) {
            throw badRequest("Transfer amount must be a whole integer VND amount");
        }
        if (amount.compareTo(BigDecimal.ONE) < 0 || amount.compareTo(MAX_TRANSFER_DECIMAL) > 0) {
            throw badRequest("Transfer amount must be between 1 and 999999999999999");
        }
        return amount.longValueExact();
    }

    private static String normalizeClientUuid(String clientUuid) {
        if (clientUuid == null || clientUuid.isBlank()) {
            throw badRequest("Client UUID is required");
        }
        String stripped = clientUuid.strip();
        if (!CANONICAL_UUID.matcher(stripped).matches()) {
            throw badRequest("Client UUID must be a canonical UUID string");
        }
        return UUID.fromString(stripped).toString().toLowerCase(Locale.ROOT);
    }

    private static String normalizeNote(String note) {
        if (note == null) {
            return null;
        }
        String stripped = note.strip();
        if (stripped.length() > 500) {
            throw badRequest("Transfer note must not exceed 500 characters");
        }
        return stripped.isEmpty() ? null : stripped;
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    private static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }

    private static ResponseStatusException notFound(String reason) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, reason);
    }
}
