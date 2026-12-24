package com.moneylens.backend.savings;

import com.moneylens.backend.category.AuthenticatedUserResolver;
import com.moneylens.backend.savings.SavingsGoalRepository.SavingsGoalRow;
import com.moneylens.backend.savings.dto.ArchiveSavingsGoalRequest;
import com.moneylens.backend.savings.dto.CreateSavingsGoalRequest;
import com.moneylens.backend.savings.dto.SavingsGoalCalculationStatus;
import com.moneylens.backend.savings.dto.SavingsGoalResponse;
import com.moneylens.backend.savings.dto.SavingsGoalStatus;
import com.moneylens.backend.savings.dto.UpdateSavingsGoalRequest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class SavingsGoalService {

    static final long MAX_AMOUNT_VND = 999_999_999_999_999L;
    private static final BigDecimal MAX_AMOUNT_DECIMAL = BigDecimal.valueOf(MAX_AMOUNT_VND);
    private static final BigDecimal LONG_MAX_DECIMAL = BigDecimal.valueOf(Long.MAX_VALUE);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100L);
    private static final BigDecimal ZERO_PERCENT = BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY);
    private static final BigDecimal HUNDRED_PERCENT = HUNDRED.setScale(2, RoundingMode.UNNECESSARY);
    private static final BigDecimal ZERO_RATIO = BigDecimal.ZERO.setScale(4, RoundingMode.UNNECESSARY);
    private static final BigDecimal ONE_RATIO = BigDecimal.ONE.setScale(4, RoundingMode.UNNECESSARY);
    private static final String DEFAULT_ICON_KEY = "target";
    private static final int DEFAULT_COLOR_INDEX = 0;

    private static final List<String> ANDROID_COLOR_PALETTE = List.of(
            "#FFE9CF",
            "#E3F1FF",
            "#FBE2EC",
            "#EEE6FF",
            "#E3F3ED",
            "#FFE9D5",
            "#E7E6F0"
    );

    private static final Pattern CANONICAL_UUID = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
    );
    private static final Pattern CANONICAL_DATE = Pattern.compile("^[1-9][0-9]{3}-[0-9]{2}-[0-9]{2}$");
    private static final DateTimeFormatter STRICT_ISO_DATE =
            DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT);
    private static final Pattern VALID_ICON_KEY = Pattern.compile("^[a-zA-Z0-9_-]{1,80}$");

    private final SavingsGoalRepository repository;
    private final AuthenticatedUserResolver userResolver;

    public SavingsGoalService(
            SavingsGoalRepository repository,
            AuthenticatedUserResolver userResolver
    ) {
        this.repository = repository;
        this.userResolver = userResolver;
    }

    public record CreateSavingsGoalResult(SavingsGoalResponse goal, boolean created) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<SavingsGoalResponse> listForSubject(
            String subject,
            boolean includeArchived,
            Boolean archived,
            String status
    ) {
        long userId = userResolver.resolveUserId(subject);
        SavingsGoalStatus statusFilter = normalizeStatusFilter(status);

        Boolean activeDbFilter;
        if (archived != null) {
            activeDbFilter = !archived;
        } else if (statusFilter == SavingsGoalStatus.ARCHIVED) {
            activeDbFilter = Boolean.FALSE;
        } else if (statusFilter == SavingsGoalStatus.IN_PROGRESS || statusFilter == SavingsGoalStatus.COMPLETED) {
            activeDbFilter = Boolean.TRUE;
        } else {
            activeDbFilter = includeArchived ? null : Boolean.TRUE;
        }

        return repository.findByUserId(userId, activeDbFilter)
                .stream()
                .map(SavingsGoalService::toResponse)
                .filter(response -> statusFilter == null || response.status() == statusFilter)
                .toList();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SavingsGoalResponse getForSubject(String subject, long goalId) {
        long userId = userResolver.resolveUserId(subject);
        if (goalId <= 0) {
            throw notFound();
        }
        return repository.findByIdAndUserId(goalId, userId)
                .map(SavingsGoalService::toResponse)
                .orElseThrow(SavingsGoalService::notFound);
    }

    @Transactional
    public CreateSavingsGoalResult createForSubject(String subject, CreateSavingsGoalRequest request) {
        long userId = userResolver.resolveUserId(subject);
        if (request == null) {
            throw badRequest("Savings goal is required");
        }

        String name = normalizeName(request.name());
        long targetAmount = normalizeTargetAmount(request.targetAmount());
        long initialAmount = request.initialAmount() == null
                ? 0L
                : normalizeInitialAmount(request.initialAmount());
        LocalDate targetDate = normalizeTargetDate(request.targetDate());
        String iconKey = request.iconKey() == null
                ? DEFAULT_ICON_KEY
                : normalizeIconKey(request.iconKey());
        int colorIndex = request.color() == null
                ? DEFAULT_COLOR_INDEX
                : normalizeColor(request.color());
        String note = normalizeNote(request.note());
        String clientUuid = normalizeClientUuid(request.clientUuid());

        if (!repository.lockUser(userId)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
        }

        if (clientUuid != null) {
            var existingByUuid = repository.findByUserIdAndClientUuid(userId, clientUuid);
            if (existingByUuid.isPresent()) {
                SavingsGoalRow existing = existingByUuid.get();
                if (!matchesCreatePayload(
                        existing, name, targetAmount, initialAmount, targetDate, iconKey, colorIndex, note)) {
                    throw conflict("Savings goal clientUuid already exists with different payload");
                }
                SavingsGoalResponse replayed = repository.findByIdAndUserId(existing.goalId(), userId)
                        .map(SavingsGoalService::toResponse)
                        .orElseThrow(SavingsGoalService::notFound);
                return new CreateSavingsGoalResult(replayed, false);
            }
        }

        final long goalId;
        try {
            goalId = repository.insertGoal(
                    userId, clientUuid, name, targetAmount, initialAmount, targetDate, iconKey, colorIndex, note);
        } catch (DuplicateKeyException ex) {
            throw conflict("Savings goal with this clientUuid already exists");
        }

        SavingsGoalResponse created = repository.findByIdAndUserId(goalId, userId)
                .map(SavingsGoalService::toResponse)
                .orElseThrow(() -> new IllegalStateException("Created savings goal could not be read back"));
        return new CreateSavingsGoalResult(created, true);
    }

    @Transactional
    public SavingsGoalResponse updateForSubject(
            String subject,
            long goalId,
            UpdateSavingsGoalRequest request
    ) {
        long userId = userResolver.resolveUserId(subject);
        if (goalId <= 0) {
            throw notFound();
        }
        if (request == null) {
            throw badRequest("Savings goal is required");
        }

        String name = normalizeName(request.name());
        long targetAmount = normalizeTargetAmount(request.targetAmount());
        Long requestedInitial = request.initialAmount() == null
                ? null
                : normalizeInitialAmount(request.initialAmount());
        LocalDate targetDate = normalizeTargetDate(request.targetDate());
        String requestedIcon = request.iconKey() == null
                ? null
                : normalizeIconKey(request.iconKey());
        Integer requestedColor = request.color() == null
                ? null
                : normalizeColor(request.color());
        String note = normalizeNote(request.note());

        if (!repository.lockUser(userId)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
        }

        SavingsGoalRow existing = repository.findByIdForUpdate(goalId)
                .orElseThrow(SavingsGoalService::notFound);

        if (existing.userId() != userId) {
            throw notFound();
        }

        long finalInitialAmount = requestedInitial != null ? requestedInitial : existing.initialAmount();
        String finalIconKey = requestedIcon != null ? requestedIcon : existing.iconKey();
        int finalColorIndex = requestedColor != null ? requestedColor : existing.colorIndex();

        int updated = repository.updateGoal(
                goalId, userId, name, targetAmount, finalInitialAmount, targetDate,
                finalIconKey, finalColorIndex, note);
        if (updated != 1) {
            throw notFound();
        }

        return repository.findByIdAndUserId(goalId, userId)
                .map(SavingsGoalService::toResponse)
                .orElseThrow(() -> new IllegalStateException("Updated savings goal could not be read back"));
    }

    @Transactional
    public SavingsGoalResponse archiveForSubject(
            String subject,
            long goalId,
            ArchiveSavingsGoalRequest request
    ) {
        long userId = userResolver.resolveUserId(subject);
        if (goalId <= 0) {
            throw notFound();
        }
        if (request == null || request.archived() == null) {
            throw badRequest("Archived flag is required");
        }

        if (!repository.lockUser(userId)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
        }

        SavingsGoalRow existing = repository.findByIdForUpdate(goalId)
                .orElseThrow(SavingsGoalService::notFound);

        if (existing.userId() != userId) {
            throw notFound();
        }

        boolean targetActive = !request.archived();
        if (existing.active() != targetActive) {
            int updated = repository.updateArchiveState(goalId, userId, targetActive);
            if (updated != 1) {
                throw notFound();
            }
        }

        return repository.findByIdAndUserId(goalId, userId)
                .map(SavingsGoalService::toResponse)
                .orElseThrow(() -> new IllegalStateException("Archived savings goal could not be read back"));
    }

    static SavingsGoalResponse toResponse(SavingsGoalRow row) {
        return toResponse(row, row.contributionsTotal());
    }

    static SavingsGoalResponse toResponse(SavingsGoalRow row, BigDecimal contributionsTotal) {
        BigDecimal safeContributions = contributionsTotal == null ? BigDecimal.ZERO : contributionsTotal;
        if (safeContributions.signum() < 0 || safeContributions.stripTrailingZeros().scale() > 0) {
            throw new IllegalStateException("Corrupted savings goal contributions total");
        }

        BigDecimal targetBd = BigDecimal.valueOf(row.targetAmount());
        BigDecimal initialBd = BigDecimal.valueOf(row.initialAmount());
        BigDecimal totalSavedBd = initialBd.add(safeContributions);
        boolean completed = totalSavedBd.compareTo(targetBd) >= 0;
        boolean archived = !row.active();

        SavingsGoalStatus status;
        if (archived) {
            status = SavingsGoalStatus.ARCHIVED;
        } else if (completed) {
            status = SavingsGoalStatus.COMPLETED;
        } else {
            status = SavingsGoalStatus.IN_PROGRESS;
        }

        int colorIdx = row.colorIndex();
        String colorHex = (colorIdx >= 0 && colorIdx < ANDROID_COLOR_PALETTE.size())
                ? ANDROID_COLOR_PALETTE.get(colorIdx)
                : ANDROID_COLOR_PALETTE.get(DEFAULT_COLOR_INDEX);

        if (totalSavedBd.compareTo(LONG_MAX_DECIMAL) > 0 || safeContributions.compareTo(LONG_MAX_DECIMAL) > 0) {
            return new SavingsGoalResponse(
                    row.goalId(),
                    row.clientUuid(),
                    row.name(),
                    row.targetAmount(),
                    row.initialAmount(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    status,
                    row.targetDate(),
                    row.iconKey(),
                    colorIdx,
                    colorHex,
                    row.note(),
                    row.active(),
                    archived,
                    row.createdAt(),
                    row.updatedAt(),
                    SavingsGoalCalculationStatus.UNAVAILABLE_OVERFLOW,
                    "Calculated savings total exceeds supported 64-bit integer VND range"
            );
        }

        BigDecimal remainingBd = targetBd.subtract(totalSavedBd).max(BigDecimal.ZERO);
        BigDecimal progressRatio;
        BigDecimal progressPercent;
        if (completed) {
            progressRatio = ONE_RATIO;
            progressPercent = HUNDRED_PERCENT;
        } else if (totalSavedBd.signum() <= 0) {
            progressRatio = ZERO_RATIO;
            progressPercent = ZERO_PERCENT;
        } else {
            progressRatio = totalSavedBd.divide(targetBd, 4, RoundingMode.HALF_UP)
                    .max(ZERO_RATIO)
                    .min(ONE_RATIO);
            progressPercent = totalSavedBd.multiply(HUNDRED)
                    .divide(targetBd, 2, RoundingMode.HALF_UP)
                    .max(ZERO_PERCENT)
                    .min(HUNDRED_PERCENT);
        }

        return new SavingsGoalResponse(
                row.goalId(),
                row.clientUuid(),
                row.name(),
                row.targetAmount(),
                row.initialAmount(),
                safeContributions.longValueExact(),
                totalSavedBd.longValueExact(),
                remainingBd.longValueExact(),
                progressPercent,
                progressRatio,
                status,
                row.targetDate(),
                row.iconKey(),
                colorIdx,
                colorHex,
                row.note(),
                row.active(),
                archived,
                row.createdAt(),
                row.updatedAt(),
                SavingsGoalCalculationStatus.AVAILABLE,
                null
        );
    }

    private static boolean matchesCreatePayload(
            SavingsGoalRow existing,
            String name,
            long targetAmount,
            long initialAmount,
            LocalDate targetDate,
            String iconKey,
            int colorIndex,
            String note
    ) {
        return existing.name().equals(name)
                && existing.targetAmount() == targetAmount
                && existing.initialAmount() == initialAmount
                && Objects.equals(existing.targetDate(), targetDate)
                && existing.iconKey().equals(iconKey)
                && existing.colorIndex() == colorIndex
                && Objects.equals(existing.note(), note);
    }

    private static SavingsGoalStatus normalizeStatusFilter(String status) {
        if (status == null) {
            return null;
        }
        String stripped = status.strip();
        if (stripped.isEmpty()) {
            throw badRequest("Invalid savings goal status filter");
        }
        try {
            return SavingsGoalStatus.valueOf(stripped);
        } catch (IllegalArgumentException ex) {
            throw badRequest("Invalid savings goal status filter");
        }
    }

    private static String normalizeName(String name) {
        if (name == null) {
            throw badRequest("Savings goal name is required");
        }
        String stripped = name.strip();
        if (stripped.isEmpty() || stripped.length() > 50 || containsControlChars(stripped)) {
            throw badRequest("Savings goal name must contain 1 to 50 valid characters");
        }
        return stripped;
    }

    private static long normalizeTargetAmount(BigDecimal targetAmount) {
        if (targetAmount == null) {
            throw badRequest("Target amount is required");
        }
        if (targetAmount.stripTrailingZeros().scale() > 0) {
            throw badRequest("Target amount must be a whole integer VND amount");
        }
        if (targetAmount.compareTo(BigDecimal.ONE) < 0 || targetAmount.compareTo(MAX_AMOUNT_DECIMAL) > 0) {
            throw badRequest("Target amount must be between 1 and 999999999999999");
        }
        return targetAmount.longValueExact();
    }

    private static long normalizeInitialAmount(BigDecimal initialAmount) {
        if (initialAmount.stripTrailingZeros().scale() > 0) {
            throw badRequest("Initial amount must be a whole integer VND amount");
        }
        if (initialAmount.compareTo(BigDecimal.ZERO) < 0 || initialAmount.compareTo(MAX_AMOUNT_DECIMAL) > 0) {
            throw badRequest("Initial amount must be between 0 and 999999999999999");
        }
        return initialAmount.longValueExact();
    }

    private static LocalDate normalizeTargetDate(String targetDate) {
        if (targetDate == null || targetDate.isBlank()) {
            throw badRequest("Target date must use canonical YYYY-MM-DD format");
        }
        String stripped = targetDate.strip();
        if (!CANONICAL_DATE.matcher(stripped).matches()) {
            throw badRequest("Target date must use canonical YYYY-MM-DD format");
        }
        try {
            return LocalDate.parse(stripped, STRICT_ISO_DATE);
        } catch (DateTimeParseException ex) {
            throw badRequest("Target date must be a valid calendar date");
        }
    }

    private static String normalizeIconKey(String iconKey) {
        String stripped = iconKey.strip();
        if (!VALID_ICON_KEY.matcher(stripped).matches()) {
            throw badRequest("Icon key must contain 1 to 80 alphanumeric, '_' or '-' characters");
        }
        return stripped;
    }

    private static int normalizeColor(Integer color) {
        if (color < 0 || color > 6) {
            throw badRequest("Color must be between 0 and 6");
        }
        return color;
    }

    private static String normalizeNote(String note) {
        if (note == null) {
            return null;
        }
        String stripped = note.strip();
        if (stripped.length() > 500 || containsControlChars(stripped)) {
            throw badRequest("Savings goal note must not exceed 500 valid characters");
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

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Savings goal not found");
    }
}
