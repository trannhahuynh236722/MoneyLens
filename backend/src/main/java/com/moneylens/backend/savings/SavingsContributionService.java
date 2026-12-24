package com.moneylens.backend.savings;

import com.moneylens.backend.category.AuthenticatedUserResolver;
import com.moneylens.backend.savings.SavingsContributionRepository.GoalOwnerRow;
import com.moneylens.backend.savings.SavingsContributionRepository.SavingsContributionRow;
import com.moneylens.backend.savings.SavingsContributionRepository.WalletOwnerRow;
import com.moneylens.backend.savings.dto.CreateSavingsContributionRequest;
import com.moneylens.backend.savings.dto.SavingsContributionResponse;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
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
public class SavingsContributionService {

    static final long MAX_AMOUNT_VND = SavingsGoalService.MAX_AMOUNT_VND;
    private static final BigDecimal MAX_AMOUNT_DECIMAL = BigDecimal.valueOf(MAX_AMOUNT_VND);
    private static final BigDecimal LONG_MAX_DECIMAL = BigDecimal.valueOf(Long.MAX_VALUE);
    private static final Pattern CANONICAL_UUID = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
    );
    private static final Pattern CANONICAL_DATE = Pattern.compile("^[1-9][0-9]{3}-[0-9]{2}-[0-9]{2}$");
    private static final DateTimeFormatter STRICT_ISO_DATE =
            DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT);

    private final SavingsContributionRepository repository;
    private final AuthenticatedUserResolver userResolver;

    public SavingsContributionService(
            SavingsContributionRepository repository,
            AuthenticatedUserResolver userResolver
    ) {
        this.repository = repository;
        this.userResolver = userResolver;
    }

    public record CreateSavingsContributionResult(SavingsContributionResponse contribution, boolean created) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<SavingsContributionResponse> listForSubject(String subject, long goalId) {
        long userId = userResolver.resolveUserId(subject);
        if (goalId <= 0) {
            throw goalNotFound();
        }
        repository.findGoalByIdAndUserId(goalId, userId)
                .orElseThrow(SavingsContributionService::goalNotFound);

        return repository.findActiveByGoalIdAndUserId(goalId, userId)
                .stream()
                .map(SavingsContributionService::toResponse)
                .toList();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SavingsContributionResponse getForSubject(String subject, long goalId, long contributionId) {
        long userId = userResolver.resolveUserId(subject);
        if (goalId <= 0) {
            throw goalNotFound();
        }
        if (contributionId <= 0) {
            throw contributionNotFound();
        }
        repository.findGoalByIdAndUserId(goalId, userId)
                .orElseThrow(SavingsContributionService::goalNotFound);

        return repository.findActiveByIdGoalIdAndUserId(contributionId, goalId, userId)
                .map(SavingsContributionService::toResponse)
                .orElseThrow(SavingsContributionService::contributionNotFound);
    }

    /**
     * Global lock order (MVP-05D3Q + MVP-05D4):
     * 1. users(user_id) FOR UPDATE [X] (serializes all per-user finance writes)
     * 2. Non-locking idempotency read on savings_contributions(user_id, client_uuid)
     * 3. savings_goals(goal_id) FOR UPDATE [X]
     * 4. wallets(wallet_id) FOR UPDATE [X] (only when walletId != null; metadata ownership/active check)
     * Never calls WalletTransferService or mutates wallet balances or transactions.
     */
    @Transactional
    public CreateSavingsContributionResult createForSubject(
            String subject,
            long goalId,
            CreateSavingsContributionRequest request
    ) {
        long userId = userResolver.resolveUserId(subject);
        if (goalId <= 0) {
            throw goalNotFound();
        }
        if (request == null) {
            throw badRequest("Savings contribution is required");
        }

        long amount = normalizeAmount(request.amount());
        LocalDate contributionDate = normalizeDate(request.date());
        String note = normalizeNote(request.note());
        String clientUuid = normalizeClientUuid(request.clientUuid());
        Long walletId = normalizeWalletId(request.walletId());

        if (!repository.lockUser(userId)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
        }

        if (clientUuid != null) {
            var existingByUuid = repository.findByUserIdAndClientUuid(userId, clientUuid);
            if (existingByUuid.isPresent()) {
                SavingsContributionRow existing = existingByUuid.get();
                if (existing.deletedAt() != null) {
                    throw conflict("Savings contribution with this clientUuid was already deleted and cannot be recreated");
                }
                if (!matchesCreatePayload(existing, goalId, amount, contributionDate, note, walletId)) {
                    throw conflict("Savings contribution clientUuid already exists with different goal or payload");
                }
                return new CreateSavingsContributionResult(toResponse(existing), false);
            }
        }

        GoalOwnerRow goal = repository.findGoalForUpdate(goalId)
                .orElseThrow(SavingsContributionService::goalNotFound);
        if (goal.userId() != userId) {
            throw goalNotFound();
        }
        if (!goal.active()) {
            throw conflict("Archived savings goal cannot receive new contributions");
        }

        if (walletId != null) {
            WalletOwnerRow wallet = repository.findWalletForUpdate(walletId)
                    .orElseThrow(SavingsContributionService::walletNotFound);
            if (wallet.userId() != userId) {
                throw walletNotFound();
            }
            if (!wallet.active()) {
                throw conflict("Archived wallet cannot be referenced by a new savings contribution");
            }
        }

        BigDecimal currentContributions = repository.sumActiveContributionsForGoal(goalId, userId);
        if (currentContributions == null || currentContributions.signum() < 0
                || currentContributions.stripTrailingZeros().scale() > 0) {
            throw new IllegalStateException("Corrupted savings goal contributions total");
        }
        BigDecimal projectedTotal = BigDecimal.valueOf(goal.initialAmount())
                .add(currentContributions)
                .add(BigDecimal.valueOf(amount));
        if (projectedTotal.compareTo(LONG_MAX_DECIMAL) > 0) {
            throw conflict("Savings contribution would overflow total saved VND amount");
        }

        final long contributionId;
        try {
            contributionId = repository.insertContribution(
                    userId, goalId, clientUuid, amount, contributionDate, note, walletId);
        } catch (DataIntegrityViolationException ex) {
            throw conflict("Savings contribution violates uniqueness or ownership constraints");
        }

        SavingsContributionResponse created = repository.findActiveByIdGoalIdAndUserId(contributionId, goalId, userId)
                .map(SavingsContributionService::toResponse)
                .orElseThrow(() -> new IllegalStateException("Created savings contribution could not be read back"));
        return new CreateSavingsContributionResult(created, true);
    }

    @Transactional
    public void deleteForSubject(String subject, long goalId, long contributionId) {
        long userId = userResolver.resolveUserId(subject);
        if (goalId <= 0) {
            throw goalNotFound();
        }
        if (contributionId <= 0) {
            throw contributionNotFound();
        }

        if (!repository.lockUser(userId)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
        }

        GoalOwnerRow goal = repository.findGoalForUpdate(goalId)
                .orElseThrow(SavingsContributionService::goalNotFound);
        if (goal.userId() != userId) {
            throw goalNotFound();
        }

        SavingsContributionRow existing = repository.findByIdForUpdate(contributionId)
                .orElseThrow(SavingsContributionService::contributionNotFound);
        if (existing.userId() != userId || existing.goalId() != goalId || existing.deletedAt() != null) {
            throw contributionNotFound();
        }

        int updated = repository.softDeleteContribution(contributionId, goalId, userId);
        if (updated != 1) {
            throw contributionNotFound();
        }
    }

    static SavingsContributionResponse toResponse(SavingsContributionRow row) {
        return new SavingsContributionResponse(
                row.contributionId(),
                row.goalId(),
                row.amount(),
                row.contributionDate(),
                row.note(),
                row.clientUuid(),
                row.walletId(),
                row.createdAt(),
                row.updatedAt()
        );
    }

    private static boolean matchesCreatePayload(
            SavingsContributionRow existing,
            long goalId,
            long amount,
            LocalDate contributionDate,
            String note,
            Long walletId
    ) {
        return existing.goalId() == goalId
                && existing.amount() == amount
                && Objects.equals(existing.contributionDate(), contributionDate)
                && Objects.equals(existing.note(), note)
                && Objects.equals(existing.walletId(), walletId);
    }

    private static long normalizeAmount(BigDecimal amount) {
        if (amount == null) {
            throw badRequest("Contribution amount is required");
        }
        if (amount.stripTrailingZeros().scale() > 0) {
            throw badRequest("Contribution amount must be a whole integer VND amount");
        }
        if (amount.compareTo(BigDecimal.ONE) < 0 || amount.compareTo(MAX_AMOUNT_DECIMAL) > 0) {
            throw badRequest("Contribution amount must be between 1 and 999999999999999");
        }
        return amount.longValueExact();
    }

    private static LocalDate normalizeDate(String date) {
        if (date == null || date.isBlank()) {
            throw badRequest("Contribution date must use canonical YYYY-MM-DD format");
        }
        String stripped = date.strip();
        if (!CANONICAL_DATE.matcher(stripped).matches()) {
            throw badRequest("Contribution date must use canonical YYYY-MM-DD format");
        }
        try {
            return LocalDate.parse(stripped, STRICT_ISO_DATE);
        } catch (DateTimeParseException ex) {
            throw badRequest("Contribution date must be a valid calendar date");
        }
    }

    private static String normalizeNote(String note) {
        if (note == null) {
            return null;
        }
        String stripped = note.strip();
        if (stripped.length() > 500 || containsControlChars(stripped)) {
            throw badRequest("Contribution note must not exceed 500 valid characters");
        }
        return stripped.isEmpty() ? null : stripped;
    }

    private static String normalizeClientUuid(String clientUuid) {
        if (clientUuid == null) {
            return null;
        }
        String stripped = clientUuid.strip();
        if (!CANONICAL_UUID.matcher(stripped).matches()) {
            throw badRequest("Client UUID must be a canonical UUID string");
        }
        return UUID.fromString(stripped).toString().toLowerCase(Locale.ROOT);
    }

    private static Long normalizeWalletId(Long walletId) {
        if (walletId == null) {
            return null;
        }
        if (walletId <= 0) {
            throw badRequest("Valid walletId is required");
        }
        return walletId;
    }

    private static boolean containsControlChars(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch == '\n' || ch == '\r' || ch == '\t') {
                continue;
            }
            if (Character.isISOControl(ch)) {
                return true;
            }
        }
        return false;
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    private static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }

    private static ResponseStatusException goalNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Savings goal not found");
    }

    private static ResponseStatusException walletNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Wallet not found");
    }

    private static ResponseStatusException contributionNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Savings contribution not found");
    }
}
