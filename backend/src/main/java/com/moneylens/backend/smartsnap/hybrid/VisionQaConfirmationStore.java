package com.moneylens.backend.smartsnap.hybrid;

import com.moneylens.backend.smartsnap.scan.SmartSnapProductConfirmationContract;
import com.moneylens.backend.smartsnap.scan.dto.ConfirmScanTransactionRequest;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Process-local, bounded QA storage. No owner database, Product Memory, or transaction service. */
final class VisionQaConfirmationStore {
    private static final int MAX_DRAFTS = 512;

    record Draft(String clientUuid, long userId, String session, String recordingDate, String currency) {}
    record Saved(long transactionId, String clientUuid, String sourceType, String transactionType, String title,
                 BigDecimal amount, long categoryId, String transactionDate, String currency, boolean qaOnly) {}
    record Result(Saved transaction, boolean replayed) {}
    private record Key(long userId, String session, String value) {}
    private record Commit(String fingerprint, Saved saved) {}

    private final VisionProductQaAccounts accounts;
    private final Map<String, Draft> drafts = new HashMap<>();
    private final Map<Key, Commit> commits = new HashMap<>();
    private final Map<String, Saved> savedByDraft = new HashMap<>();

    VisionQaConfirmationStore(VisionProductQaAccounts accounts) {
        this.accounts = accounts;
    }

    synchronized Draft allocate(long userId, String session) {
        var profile = accounts.profile(userId);
        if (drafts.size() >= MAX_DRAFTS) throw error(HttpStatus.TOO_MANY_REQUESTS, "QA draft limit");
        String uuid = UUID.randomUUID().toString();
        var draft = new Draft(uuid, userId, session, profile.recordingDate(), profile.currency());
        drafts.put(uuid, draft);
        return draft;
    }

    synchronized Result confirm(long userId, String session, List<String> keys, boolean confirmed, String currency,
                                ConfirmScanTransactionRequest request) {
        if (!confirmed) throw error(HttpStatus.BAD_REQUEST, "Explicit QA confirmation required");
        var validated = SmartSnapProductConfirmationContract.validate(userId, keys, request);
        var draft = drafts.get(validated.clientUuid());
        if (draft == null || draft.userId() != userId || !draft.session().equals(session)) {
            throw error(HttpStatus.NOT_FOUND, "QA draft not found");
        }
        var profile = accounts.profile(userId);
        if (!draft.currency().equals(currency) || !profile.currency().equals(currency)
                || !draft.recordingDate().equals(validated.transactionDate().toLocalDate().toString())) {
            throw error(HttpStatus.BAD_REQUEST, "Invalid QA currency or recording date");
        }
        int minorUnits = java.util.Currency.getInstance(currency).getDefaultFractionDigits();
        if (validated.amount().stripTrailingZeros().scale() > minorUnits) {
            throw error(HttpStatus.BAD_REQUEST, "Amount precision does not match QA currency");
        }
        var key = new Key(userId, session, validated.idempotencyKey());
        var prior = commits.get(key);
        if (prior != null) {
            if (!prior.fingerprint().equals(validated.fingerprint())) {
                throw error(HttpStatus.CONFLICT, "QA confirmation changed for this key");
            }
            return new Result(prior.saved(), true);
        }
        if (savedByDraft.containsKey(draft.clientUuid())) throw error(HttpStatus.CONFLICT, "QA draft already saved");
        if (profile.categories().stream().noneMatch(category -> category.categoryId() == validated.categoryId()
                && category.active() && !category.archived() && "EXPENSE".equals(category.type()))) {
            throw error(HttpStatus.BAD_REQUEST, "Category not available to QA account");
        }
        var saved = new Saved(savedByDraft.size() + 1L, draft.clientUuid(), "PRODUCT_SCAN", "EXPENSE",
                validated.title(), validated.amount(), validated.categoryId(), validated.transactionDate()
                .format(java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss")), currency, true);
        commits.put(key, new Commit(validated.fingerprint(), saved));
        savedByDraft.put(draft.clientUuid(), saved);
        return new Result(saved, false);
    }

    synchronized int savedCount() {
        return savedByDraft.size();
    }

    private static ResponseStatusException error(HttpStatus status, String reason) {
        return new ResponseStatusException(status, reason);
    }
}
