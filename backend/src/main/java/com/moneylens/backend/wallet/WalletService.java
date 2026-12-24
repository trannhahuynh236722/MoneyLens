package com.moneylens.backend.wallet;

import com.moneylens.backend.category.AuthenticatedUserResolver;
import com.moneylens.backend.wallet.WalletRepository.WalletRow;
import com.moneylens.backend.wallet.dto.ArchiveWalletRequest;
import com.moneylens.backend.wallet.dto.CreateWalletRequest;
import com.moneylens.backend.wallet.dto.UpdateWalletRequest;
import com.moneylens.backend.wallet.dto.WalletResponse;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class WalletService {

    static final long MAX_BALANCE_VND = 999_999_999_999_999L;
    private static final BigDecimal MAX_BALANCE_DECIMAL = BigDecimal.valueOf(MAX_BALANCE_VND);
    private static final String DEFAULT_ICON_KEY = "wallet";
    private static final Pattern CANONICAL_UUID = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
    );

    private final WalletRepository walletRepository;
    private final AuthenticatedUserResolver userResolver;

    public WalletService(
            WalletRepository walletRepository,
            AuthenticatedUserResolver userResolver
    ) {
        this.walletRepository = walletRepository;
        this.userResolver = userResolver;
    }

    public record CreateWalletResult(WalletResponse wallet, boolean created) {}

    public List<WalletResponse> listForSubject(String subject, boolean includeArchived) {
        long userId = userResolver.resolveUserId(subject);
        return walletRepository.findByUserId(userId, includeArchived)
                .stream()
                .map(WalletService::toResponse)
                .toList();
    }

    public WalletResponse getForSubject(String subject, long walletId) {
        long userId = userResolver.resolveUserId(subject);
        if (walletId <= 0) {
            throw notFound();
        }
        return walletRepository.findByIdAndUserId(walletId, userId)
                .map(WalletService::toResponse)
                .orElseThrow(WalletService::notFound);
    }

    @Transactional
    public CreateWalletResult createForSubject(String subject, CreateWalletRequest request) {
        long userId = userResolver.resolveUserId(subject);
        if (request == null) {
            throw badRequest("Wallet is required");
        }
        String name = normalizeName(request.name());
        String kind = normalizeKind(request.kind());
        long openingBalance = normalizeOpeningBalance(request.openingBalance());
        String iconKey = normalizeIconKey(request.iconKey());
        String clientUuid = normalizeClientUuid(request.clientUuid());
        boolean makeDefault = Boolean.TRUE.equals(request.defaultWallet());

        if (!walletRepository.lockUser(userId)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
        }

        // User-level X lock is already held; avoid FOR UPDATE / empty-range UPDATE gap locks on wallets.
        if (clientUuid != null) {
            var existingByUuid = walletRepository.findByUserIdAndClientUuid(userId, clientUuid);
            if (existingByUuid.isPresent()) {
                WalletRow existing = existingByUuid.get();
                if (!matchesCreatePayload(existing, name, kind, openingBalance, iconKey)) {
                    throw conflict("Wallet clientUuid already exists with different payload");
                }
                return new CreateWalletResult(toResponse(existing), false);
            }
        }

        var existingWallets = walletRepository.findUserWallets(userId);
        boolean duplicateName = existingWallets.stream()
                .anyMatch(w -> w.name().equalsIgnoreCase(name));
        if (duplicateName) {
            throw conflict("Wallet with this name already exists");
        }

        if (makeDefault && existingWallets.stream().anyMatch(WalletRow::defaultWallet)) {
            walletRepository.clearDefaultWallet(userId);
        }

        final long walletId;
        try {
            walletId = walletRepository.insertWallet(
                    userId, clientUuid, name, kind, openingBalance, iconKey, makeDefault);
        } catch (DuplicateKeyException ex) {
            throw conflict("Wallet with this name or clientUuid already exists");
        }

        WalletResponse created = walletRepository.findByIdAndUserId(walletId, userId)
                .map(WalletService::toResponse)
                .orElseThrow(() -> new IllegalStateException("Created wallet could not be read back"));
        return new CreateWalletResult(created, true);
    }

    @Transactional
    public WalletResponse updateForSubject(String subject, long walletId, UpdateWalletRequest request) {
        long userId = userResolver.resolveUserId(subject);
        if (walletId <= 0) {
            throw notFound();
        }
        if (request == null) {
            throw badRequest("Wallet is required");
        }
        String name = normalizeName(request.name());
        String kind = normalizeKind(request.kind());
        long openingBalance = normalizeOpeningBalance(request.openingBalance());
        String iconKey = normalizeIconKey(request.iconKey());

        if (!walletRepository.lockUser(userId)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
        }

        var userWallets = walletRepository.findUserWallets(userId);
        WalletRow existing = walletRepository.findByIdForUpdate(walletId)
                .orElseThrow(WalletService::notFound);

        if (existing.userId() != userId) {
            throw notFound();
        }

        if (!existing.active() && Boolean.TRUE.equals(request.defaultWallet())) {
            throw conflict("Archived wallet cannot be set as default");
        }

        boolean duplicateName = userWallets.stream()
                .anyMatch(w -> w.walletId() != walletId && w.name().equalsIgnoreCase(name));
        if (duplicateName) {
            throw conflict("Wallet with this name already exists");
        }

        boolean desiredDefault;
        if (!existing.active()) {
            desiredDefault = false;
        } else if (request.defaultWallet() != null) {
            desiredDefault = request.defaultWallet();
        } else {
            desiredDefault = existing.defaultWallet();
        }

        if (desiredDefault && userWallets.stream().anyMatch(w -> w.walletId() != walletId && w.defaultWallet())) {
            walletRepository.clearDefaultWalletExcept(userId, walletId);
        }

        try {
            int updated = walletRepository.updateWallet(
                    walletId, userId, name, kind, openingBalance, iconKey, desiredDefault);
            if (updated != 1) {
                throw notFound();
            }
        } catch (DuplicateKeyException ex) {
            throw conflict("Wallet with this name already exists");
        }

        return walletRepository.findByIdAndUserId(walletId, userId)
                .map(WalletService::toResponse)
                .orElseThrow(() -> new IllegalStateException("Updated wallet could not be read back"));
    }

    @Transactional
    public WalletResponse archiveForSubject(String subject, long walletId, ArchiveWalletRequest request) {
        long userId = userResolver.resolveUserId(subject);
        if (walletId <= 0) {
            throw notFound();
        }
        if (request == null || request.archived() == null) {
            throw badRequest("Archived flag is required");
        }

        if (!walletRepository.lockUser(userId)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
        }

        WalletRow existing = walletRepository.findByIdForUpdate(walletId)
                .orElseThrow(WalletService::notFound);

        if (existing.userId() != userId) {
            throw notFound();
        }

        boolean targetArchived = request.archived();
        if (targetArchived && existing.active()) {
            int updated = walletRepository.updateArchiveState(walletId, userId, false, false);
            if (updated != 1) {
                throw notFound();
            }
        } else if (!targetArchived && !existing.active()) {
            int updated = walletRepository.updateArchiveState(walletId, userId, true, false);
            if (updated != 1) {
                throw notFound();
            }
        }

        return walletRepository.findByIdAndUserId(walletId, userId)
                .map(WalletService::toResponse)
                .orElseThrow(() -> new IllegalStateException("Archived wallet could not be read back"));
    }

    @Transactional
    public WalletResponse setDefaultForSubject(String subject, long walletId) {
        long userId = userResolver.resolveUserId(subject);
        if (walletId <= 0) {
            throw notFound();
        }

        if (!walletRepository.lockUser(userId)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
        }

        var userWallets = walletRepository.findUserWallets(userId);
        WalletRow existing = walletRepository.findByIdForUpdate(walletId)
                .orElseThrow(WalletService::notFound);

        if (existing.userId() != userId) {
            throw notFound();
        }
        if (!existing.active()) {
            throw conflict("Archived wallet cannot be set as default");
        }

        if (userWallets.stream().anyMatch(w -> w.walletId() != walletId && w.defaultWallet())) {
            walletRepository.clearDefaultWalletExcept(userId, walletId);
        }
        int updated = walletRepository.setDefaultWallet(walletId, userId, true);
        if (updated != 1) {
            throw notFound();
        }

        return walletRepository.findByIdAndUserId(walletId, userId)
                .map(WalletService::toResponse)
                .orElseThrow(() -> new IllegalStateException("Default wallet could not be read back"));
    }

    static WalletResponse toResponse(WalletRow row) {
        return new WalletResponse(
                row.walletId(),
                row.clientUuid(),
                row.name(),
                row.kind(),
                row.openingBalance(),
                row.iconKey(),
                row.defaultWallet(),
                row.active(),
                !row.active(),
                row.createdAt(),
                row.updatedAt()
        );
    }

    private static boolean matchesCreatePayload(
            WalletRow existing,
            String name,
            String kind,
            long openingBalance,
            String iconKey
    ) {
        return existing.name().equals(name)
                && existing.kind().equals(kind)
                && existing.openingBalance() == openingBalance
                && existing.iconKey().equals(iconKey);
    }

    private static String normalizeName(String name) {
        if (name == null) {
            throw badRequest("Wallet name is required");
        }
        String stripped = name.strip();
        if (stripped.isEmpty() || stripped.length() > 50) {
            throw badRequest("Wallet name must contain 1 to 50 characters");
        }
        return stripped;
    }

    private static String normalizeKind(String kind) {
        if (!"CASH".equals(kind) && !"BANK".equals(kind) && !"EWALLET".equals(kind)) {
            throw badRequest("Invalid wallet kind");
        }
        return kind;
    }

    private static long normalizeOpeningBalance(BigDecimal openingBalance) {
        if (openingBalance == null) {
            throw badRequest("Opening balance is required");
        }
        if (openingBalance.compareTo(BigDecimal.ZERO) < 0
                || openingBalance.compareTo(MAX_BALANCE_DECIMAL) > 0) {
            throw badRequest("Opening balance must be between 0 and 999999999999999");
        }
        if (openingBalance.stripTrailingZeros().scale() > 0) {
            throw badRequest("Opening balance must be a whole integer VND amount");
        }
        return openingBalance.longValueExact();
    }

    private static String normalizeIconKey(String iconKey) {
        if (iconKey == null) {
            return DEFAULT_ICON_KEY;
        }
        String stripped = iconKey.strip();
        if (stripped.isEmpty() || stripped.length() > 80) {
            throw badRequest("Icon key must contain 1 to 80 characters");
        }
        return stripped;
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

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    private static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Wallet not found");
    }
}
