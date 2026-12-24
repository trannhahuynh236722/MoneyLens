package com.moneylens.backend.smartsnap.scan;

import com.moneylens.backend.smartsnap.scan.dto.ConfirmScanTransactionRequest;
import com.moneylens.backend.smartsnap.scan.dto.ConfirmScanTransactionResponse;
import com.moneylens.backend.transaction.TransactionRepository;
import com.moneylens.backend.transaction.TransactionItems;
import com.moneylens.backend.transaction.dto.TransactionItemResponse;
import com.moneylens.backend.transaction.dto.ReceiptBreakdown;
import com.moneylens.backend.wallet.assignment.TransactionWalletService;
import com.moneylens.backend.wallet.assignment.dto.AssignTransactionWalletRequest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Atomic financial persistence service for explicitly confirmed Smart Snap scan transactions.
 *
 * Locking order matches existing Finance modules to prevent cross-module deadlocks:
 * users(user_id) FOR UPDATE -> wallets(wallet_id) FOR UPDATE -> categories(category_id) FOR UPDATE
 * -> snaps -> transactions -> smart_snap_transaction_links -> transaction_wallet_assignments
 * -> smart_snap_scan_confirm_idempotency.
 */
@Service
public class SmartSnapScanTransactionService {

    private static final Pattern UUID_V4 = Pattern.compile(
            "^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$"
    );
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("9999999999999.99");

    private final SmartSnapScanTransactionRepository repository;
    private final TransactionRepository transactionRepository;
    private final TransactionWalletService transactionWalletService;
    private final SmartSnapScanTransactionProperties properties;
    private final ObjectMapper objectMapper;

    public SmartSnapScanTransactionService(
            SmartSnapScanTransactionRepository repository,
            TransactionRepository transactionRepository,
            TransactionWalletService transactionWalletService,
            SmartSnapScanTransactionProperties properties,
            ObjectMapper objectMapper
    ) {
        this.repository = repository;
        this.transactionRepository = transactionRepository;
        this.transactionWalletService = transactionWalletService;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    public record ConfirmResult(String responseJson, boolean replayed) {}

    public record CommitProof(long transactionId, long snapId, String clientUuid,
            String requestFingerprint, String sourceType, String title, BigDecimal amount,
            List<TransactionItemResponse> items) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CommitProof lookupCommit(long userId, String clientUuid, List<String> keys, String fingerprint) {
        String key = validateIdempotencyHeader(keys);
        if (!UUID_V4.matcher(clientUuid).matches() || fingerprint == null || !fingerprint.matches("[0-9a-f]{64}")) {
            throw badRequest("INVALID_COMMIT_LOOKUP", "Invalid confirmation identifiers");
        }
        var link = repository.findLinkByUserAndClientUuid(userId, clientUuid)
                .orElseThrow(() -> new SmartSnapScanTransactionException(
                        HttpStatus.NOT_FOUND, "COMMIT_EVIDENCE_NOT_FOUND", "No matching commit evidence"));
        var idem = repository.findIdempotencyRecord(userId, key)
                .filter(record -> record.transactionId() == link.transactionId()
                        && record.snapId() == link.snapId() && fingerprint.equals(record.requestFingerprint()))
                .orElseThrow(() -> new SmartSnapScanTransactionException(
                        HttpStatus.CONFLICT, "COMMIT_EVIDENCE_MISMATCH", "Confirmation identifiers do not match"));
        var transaction = transactionRepository.findByIdAndUserId(link.transactionId(), userId)
                .orElseThrow(() -> new SmartSnapScanTransactionException(
                        HttpStatus.GONE, "COMMITTED_TRANSACTION_UNAVAILABLE", "Committed transaction is unavailable"));
        verifyPersistedSnapshotIntegrity(idem);
        var snapshot = objectMapper.readValue(idem.responseBody(), ConfirmScanTransactionResponse.class);
        if (!clientUuid.equals(snapshot.clientUuid()) || !"EXPENSE".equals(snapshot.transactionType())
                || !snapshot.transactionType().equals(transaction.transactionType())
                || snapshot.sourceType() == null || !snapshot.sourceType().equals(transaction.sourceType())
                || snapshot.title() == null || snapshot.amount() == null) {
            throw new SmartSnapScanTransactionException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "IDEMPOTENCY_RECORD_CORRUPTED", "Persisted confirmation snapshot is invalid");
        }
        return new CommitProof(link.transactionId(), link.snapId(), clientUuid, idem.requestFingerprint(),
                snapshot.sourceType(), snapshot.title(), snapshot.amount(),
                snapshot.items() == null ? List.of() : snapshot.items());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public ConfirmResult confirmScanTransaction(
            long userId,
            List<String> idempotencyKeyHeaders,
            ConfirmScanTransactionRequest request
    ) {
        if (!properties.enabled()) {
            throw new SmartSnapScanTransactionException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "SMART_SNAP_SCAN_TX_DISABLED",
                    "Smart Snap scan transaction confirmation is currently disabled"
            );
        }

        String idempotencyKey = validateIdempotencyHeader(idempotencyKeyHeaders);
        ValidatedRequest validated = validateRequest(request);
        final List<TransactionItemResponse> items;
        final ReceiptBreakdown breakdown;
        try {
            items = TransactionItems.normalize(request.items());
            breakdown = TransactionItems.normalize(request.receiptBreakdown());
        } catch (IllegalArgumentException ex) {
            throw badRequest("INVALID_TRANSACTION_ITEMS", ex.getMessage());
        }
        String legacyFingerprint = SmartSnapScanTransactionFingerprint.compute(
                userId,
                validated.clientUuid(),
                validated.snapId(),
                validated.sourceType(),
                validated.title(),
                validated.amount(),
                validated.transactionDate(),
                validated.categoryId(),
                validated.walletId(),
                validated.merchantName(),
                validated.note()
        );
        String fingerprint = SmartSnapScanTransactionFingerprint.withItems(legacyFingerprint, items, breakdown);

        // 1. Global per-user serialization lock (compatible with WalletService, TransactionWalletService, WalletTransferService).
        var user = repository.lockUserForUpdate(userId)
                .orElseThrow(() -> new SmartSnapScanTransactionException(
                        HttpStatus.UNAUTHORIZED,
                        "INVALID_AUTHENTICATED_USER",
                        "Authenticated user account not found"
                ));
        if (!user.isActive()) {
            throw new SmartSnapScanTransactionException(
                    HttpStatus.FORBIDDEN,
                    "ACCOUNT_INELIGIBLE",
                    "Account is not eligible to confirm scan transactions"
            );
        }

        // 2. Durable idempotency check BEFORE business/active checks so replays after commit or soft-delete stay stable.
        var existingIdem = repository.findIdempotencyRecord(userId, idempotencyKey);
        if (existingIdem.isPresent()) {
            var record = existingIdem.get();
            if (!record.requestFingerprint().equals(fingerprint)) {
                throw new SmartSnapScanTransactionException(
                        HttpStatus.CONFLICT,
                        "IDEMPOTENCY_PAYLOAD_MISMATCH",
                        "Idempotency-Key was already used with a different confirmed payload"
                );
            }
            verifyPersistedSnapshotIntegrity(record);
            return new ConfirmResult(record.responseBody(), true);
        }

        // 3. Prevent confirming the same client draft or Snap twice even with a different Idempotency-Key.
        if (repository.findLinkByUserAndClientUuid(userId, validated.clientUuid()).isPresent()) {
            throw new SmartSnapScanTransactionException(
                    HttpStatus.CONFLICT,
                    "SCAN_DRAFT_ALREADY_CONFIRMED",
                    "This scan draft has already been confirmed into a transaction"
            );
        }
        if (validated.snapId() != null && repository.findLinkBySnapId(validated.snapId()).isPresent()) {
            var existingSnap = repository.findSnapByIdForUpdate(validated.snapId());
            if (existingSnap.isEmpty() || existingSnap.get().userId() != userId) {
                throw new SmartSnapScanTransactionException(
                        HttpStatus.NOT_FOUND,
                        "SNAP_NOT_FOUND",
                        "Snap not found"
                );
            }
            throw new SmartSnapScanTransactionException(
                    HttpStatus.CONFLICT,
                    "SNAP_ALREADY_CONFIRMED",
                    "This Snap has already been confirmed into a transaction"
            );
        }

        // 4. Validate optional wallet (users -> wallets lock order; never silently defaults).
        if (validated.walletId() != null) {
            var wallet = repository.findWalletForUpdate(validated.walletId())
                    .orElseThrow(() -> new SmartSnapScanTransactionException(
                            HttpStatus.NOT_FOUND,
                            "WALLET_NOT_FOUND",
                            "Wallet not found"
                    ));
            if (wallet.userId() != userId) {
                throw new SmartSnapScanTransactionException(
                        HttpStatus.NOT_FOUND,
                        "WALLET_NOT_FOUND",
                        "Wallet not found"
                );
            }
            if (!wallet.active()) {
                throw new SmartSnapScanTransactionException(
                        HttpStatus.CONFLICT,
                        "WALLET_ARCHIVED",
                        "Archived wallet cannot be used for a confirmed scan transaction"
                );
            }
        }

        // 5. Validate required EXPENSE category visible to the authenticated user.
        var category = repository.findVisibleCategoryForUpdate(validated.categoryId(), userId)
                .orElseThrow(() -> new SmartSnapScanTransactionException(
                        HttpStatus.NOT_FOUND,
                        "CATEGORY_NOT_FOUND",
                        "Category not found"
                ));
        if (!category.active()) {
            throw new SmartSnapScanTransactionException(
                    HttpStatus.FORBIDDEN,
                    "CATEGORY_INACTIVE",
                    "Category is inactive"
            );
        }
        if (!"EXPENSE".equals(category.type())) {
            throw new SmartSnapScanTransactionException(
                    HttpStatus.BAD_REQUEST,
                    "CATEGORY_TYPE_MISMATCH",
                    "Scan confirmation requires an EXPENSE category"
            );
        }

        try {
            // 6. Create (status=PENDING, image_url=NULL, mapped scan_type) or safely reuse user's non-deleted Snap.
            long resolvedSnapId = resolveOrCreateSnap(userId, validated);

            // 7. Insert financial EXPENSE transaction with exact source_type and source_snap_id linkage.
            long transactionId = repository.insertScanExpenseTransaction(
                    userId,
                    validated.categoryId(),
                    resolvedSnapId,
                    validated.sourceType(),
                    validated.title(),
                    validated.amount(),
                    validated.merchantName(),
                    validated.transactionDate(),
                    validated.note()
            );

            if (!items.isEmpty()) transactionRepository.insertItems(transactionId, userId, items);
            if (breakdown != null) transactionRepository.saveReceiptBreakdown(transactionId, userId, breakdown);

            // 8. Persist DB-enforced ownership-safe 1-to-1 Snap-to-transaction link.
            repository.insertSnapTransactionLink(
                    resolvedSnapId,
                    transactionId,
                    userId,
                    validated.clientUuid(),
                    validated.sourceType()
            );

            // 9. Reuse existing TransactionWalletService in the SAME transaction (Propagation.REQUIRED).
            Long assignedWalletId = null;
            boolean walletAssigned = false;
            if (validated.walletId() != null) {
                var assigned = transactionWalletService.assignForSubject(
                        Long.toString(userId),
                        transactionId,
                        new AssignTransactionWalletRequest(validated.walletId())
                );
                assignedWalletId = assigned.walletId();
                walletAssigned = assigned.assigned();
            }

            // 10. Transition Snap to CONFIRMED + confirmed_at in the SAME ACID transaction.
            int confirmedCount = repository.markSnapConfirmed(
                    resolvedSnapId,
                    userId,
                    validated.clientUuid(),
                    validated.sourceType()
            );
            if (confirmedCount != 1) {
                throw new SmartSnapScanTransactionException(
                        HttpStatus.CONFLICT,
                        "SNAP_CONFIRMATION_STATE_INVALID",
                        "Snap could not be transitioned to CONFIRMED"
                );
            }

            // 11. Read back persisted transaction and atomically save durable idempotency snapshot.
            var persistedTx = transactionRepository.findCreatedByIdAndUserId(transactionId, userId);
            persistedTx = persistedTx.withItems(items, breakdown);
            var response = new ConfirmScanTransactionResponse(
                    persistedTx.transactionId(),
                    resolvedSnapId,
                    validated.clientUuid(),
                    persistedTx.sourceType(),
                    persistedTx.transactionType(),
                    persistedTx.title(),
                    persistedTx.amount(),
                    persistedTx.merchantName(),
                    persistedTx.transactionDate(),
                    persistedTx.categoryId(),
                    assignedWalletId,
                    walletAssigned,
                    persistedTx.note(),
                    persistedTx.items(),
                    persistedTx.receiptBreakdown(),
                    persistedTx.calculatedItemsTotal(),
                    persistedTx.itemTotalWarning()
            );
            String responseJson = objectMapper.writeValueAsString(response);

            repository.insertIdempotencyRecord(
                    userId,
                    idempotencyKey,
                    validated.clientUuid(),
                    fingerprint,
                    resolvedSnapId,
                    transactionId,
                    responseJson
            );

            return new ConfirmResult(responseJson, false);
        } catch (SmartSnapScanTransactionException ex) {
            throw ex;
        } catch (DataIntegrityViolationException ex) {
            throw new SmartSnapScanTransactionException(
                    HttpStatus.CONFLICT,
                    "SCAN_TRANSACTION_CONFLICT",
                    "Scan transaction confirmation violates integrity constraints"
            );
        }
    }

    private long resolveOrCreateSnap(long userId, ValidatedRequest validated) {
        if (validated.snapId() != null) {
            var snap = repository.findSnapByIdForUpdate(validated.snapId())
                    .orElseThrow(() -> new SmartSnapScanTransactionException(
                            HttpStatus.NOT_FOUND,
                            "SNAP_NOT_FOUND",
                            "Snap not found"
                    ));
            if (snap.userId() != userId) {
                throw new SmartSnapScanTransactionException(
                        HttpStatus.NOT_FOUND,
                        "SNAP_NOT_FOUND",
                        "Snap not found"
                );
            }
            if ("DELETED".equals(snap.status())) {
                throw new SmartSnapScanTransactionException(
                        HttpStatus.CONFLICT,
                        "SNAP_DELETED",
                        "Deleted Snap cannot be confirmed into a transaction"
                );
            }
            if ("CONFIRMED".equals(snap.status()) || repository.findLinkBySnapId(snap.snapId()).isPresent()) {
                throw new SmartSnapScanTransactionException(
                        HttpStatus.CONFLICT,
                        "SNAP_ALREADY_CONFIRMED",
                        "This Snap has already been confirmed into a transaction"
                );
            }
            if (snap.clientUuid() != null && !snap.clientUuid().equals(validated.clientUuid())) {
                throw new SmartSnapScanTransactionException(
                        HttpStatus.CONFLICT,
                        "SNAP_CLIENT_UUID_MISMATCH",
                        "Snap is already bound to a different clientUuid"
                );
            }
            return snap.snapId();
        }

        var existingSnap = repository.findSnapByUserAndClientUuid(userId, validated.clientUuid());
        if (existingSnap.isPresent()) {
            var snap = existingSnap.get();
            if ("DELETED".equals(snap.status())) {
                throw new SmartSnapScanTransactionException(
                        HttpStatus.CONFLICT,
                        "SNAP_DELETED",
                        "Deleted Snap cannot be confirmed into a transaction"
                );
            }
            if ("CONFIRMED".equals(snap.status()) || repository.findLinkBySnapId(snap.snapId()).isPresent()) {
                throw new SmartSnapScanTransactionException(
                        HttpStatus.CONFLICT,
                        "SCAN_DRAFT_ALREADY_CONFIRMED",
                        "This scan draft has already been confirmed into a transaction"
                );
            }
            return snap.snapId();
        }

        return repository.insertMetadataOnlySnap(userId, validated.clientUuid(), validated.sourceType());
    }

    private void verifyPersistedSnapshotIntegrity(SmartSnapScanTransactionRepository.IdempotencyRecord record) {
        if (record.responseStatus() != 201 || record.responseBody() == null || record.responseBody().isBlank()) {
            throw new SmartSnapScanTransactionException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "IDEMPOTENCY_RECORD_CORRUPTED",
                    "Persisted confirmation snapshot is invalid"
            );
        }
        try {
            var tree = objectMapper.readTree(record.responseBody());
            if (tree.get("transactionId").asLong() != record.transactionId()
                    || tree.get("snapId").asLong() != record.snapId()) {
                throw new SmartSnapScanTransactionException(
                        HttpStatus.INTERNAL_SERVER_ERROR,
                        "IDEMPOTENCY_RECORD_CORRUPTED",
                        "Persisted confirmation snapshot identifiers mismatch"
                );
            }
        } catch (SmartSnapScanTransactionException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new SmartSnapScanTransactionException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "IDEMPOTENCY_RECORD_CORRUPTED",
                    "Persisted confirmation snapshot could not be parsed"
            );
        }
    }

    static String validateIdempotencyHeader(List<String> keys) {
        if (keys == null || keys.size() != 1 || keys.getFirst() == null
                || !UUID_V4.matcher(keys.getFirst()).matches()) {
            throw new SmartSnapScanTransactionException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key header must be a single lowercase UUID v4"
            );
        }
        return keys.getFirst();
    }

    record ValidatedRequest(
            String clientUuid,
            Long snapId,
            SmartSnapScanSourceType sourceType,
            String title,
            BigDecimal amount,
            LocalDateTime transactionDate,
            long categoryId,
            Long walletId,
            String merchantName,
            String note
    ) {}

    static ValidatedRequest validateRequest(ConfirmScanTransactionRequest request) {
        if (request == null) {
            throw badRequest("INVALID_SCAN_TRANSACTION_REQUEST", "Request body is required");
        }
        if (request.clientUuid() == null || !UUID_V4.matcher(request.clientUuid()).matches()) {
            throw badRequest("INVALID_CLIENT_UUID", "clientUuid must be a lowercase UUID v4");
        }
        if (request.snapId() != null && request.snapId() <= 0) {
            throw badRequest("INVALID_SNAP_ID", "snapId must be positive");
        }
        var sourceType = SmartSnapScanSourceType.fromWireValue(request.sourceType())
                .orElseThrow(() -> badRequest(
                        "INVALID_SOURCE_TYPE",
                        "sourceType must be one of RECEIPT_SCAN, PRODUCT_SCAN, BARCODE_SCAN, BASKET_SCAN"
                ));

        if (request.title() == null || request.title().isBlank()) {
            throw badRequest("INVALID_TITLE", "title must contain 1 to 180 characters");
        }
        String title = request.title().strip();
        if (title.isEmpty() || title.length() > 180) {
            throw badRequest("INVALID_TITLE", "title must contain 1 to 180 characters");
        }

        BigDecimal amount = request.amount();
        if (amount == null || amount.signum() <= 0 || amount.scale() > 2 || amount.compareTo(MAX_AMOUNT) > 0) {
            throw badRequest("INVALID_AMOUNT", "amount must be positive and fit DECIMAL(15,2)");
        }
        BigDecimal normalizedAmount = amount.setScale(2, RoundingMode.UNNECESSARY);

        LocalDateTime date = request.transactionDate();
        if (date == null || date.getYear() < 1000 || date.getYear() > 9999 || date.getNano() != 0) {
            throw badRequest("INVALID_TRANSACTION_DATE", "transactionDate must be a valid SQL DATETIME at second precision");
        }

        if (request.categoryId() == null || request.categoryId() <= 0) {
            throw badRequest("INVALID_CATEGORY_ID", "categoryId must be a positive EXPENSE category ID");
        }
        if (request.walletId() != null && request.walletId() <= 0) {
            throw badRequest("INVALID_WALLET_ID", "walletId must be positive when provided");
        }

        String merchantName = null;
        if (request.merchantName() != null) {
            String trimmed = request.merchantName().strip();
            if (trimmed.length() > 180) {
                throw badRequest("INVALID_MERCHANT_NAME", "merchantName must not exceed 180 characters");
            }
            if (!trimmed.isEmpty()) {
                merchantName = trimmed;
            }
        }

        String note = null;
        if (request.note() != null) {
            if (request.note().getBytes(StandardCharsets.UTF_8).length > 65535) {
                throw badRequest("INVALID_NOTE", "note exceeds SQL TEXT size");
            }
            String trimmed = request.note().strip();
            if (!trimmed.isEmpty()) {
                note = trimmed;
            }
        }

        return new ValidatedRequest(
                request.clientUuid(),
                request.snapId(),
                sourceType,
                title,
                normalizedAmount,
                date,
                request.categoryId(),
                request.walletId(),
                merchantName,
                note
        );
    }

    private static SmartSnapScanTransactionException badRequest(String code, String message) {
        return new SmartSnapScanTransactionException(HttpStatus.BAD_REQUEST, code, message);
    }
}
