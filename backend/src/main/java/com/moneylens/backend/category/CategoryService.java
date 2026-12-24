package com.moneylens.backend.category;

import com.moneylens.backend.category.CategoryRepository.CategoryRow;
import com.moneylens.backend.category.dto.ArchiveCategoryRequest;
import com.moneylens.backend.category.dto.CategoryResponse;
import com.moneylens.backend.category.dto.CreateCategoryRequest;
import com.moneylens.backend.category.dto.UpdateCategoryRequest;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CategoryService {

    private static final Pattern HEX_COLOR = Pattern.compile("^#[0-9A-Fa-f]{6}$");

    private final CategoryRepository categoryRepository;
    private final AuthenticatedUserResolver userResolver;

    public CategoryService(
            CategoryRepository categoryRepository,
            AuthenticatedUserResolver userResolver
    ) {
        this.categoryRepository = categoryRepository;
        this.userResolver = userResolver;
    }

    public List<CategoryResponse> listForSubject(String subject, String typeFilter, boolean includeArchived) {
        long userId = userResolver.resolveUserId(subject);
        String normalizedType = null;
        if (typeFilter != null) {
            normalizedType = normalizeType(typeFilter);
        }
        return categoryRepository.findVisibleCategories(userId, normalizedType, includeArchived)
                .stream()
                .map(CategoryService::toResponse)
                .toList();
    }

    @Transactional
    public CategoryResponse createForSubject(String subject, CreateCategoryRequest request) {
        long userId = userResolver.resolveUserId(subject);
        if (request == null) {
            throw badRequest("Category is required");
        }
        String type = normalizeType(request.type());
        String name = normalizeName(request.name());
        String iconKey = normalizeIconKey(request.iconKey());
        String colorHex = normalizeColorHex(request.colorHex());
        boolean makeDefault = Boolean.TRUE.equals(request.defaultCategory());

        if (makeDefault && !"EXPENSE".equals(type)) {
            throw badRequest("Only EXPENSE categories can be set as default");
        }

        if (!categoryRepository.lockUser(userId)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
        }

        // User-level X lock is already held; avoid FOR UPDATE / empty-range UPDATE gap locks on categories.
        var existingCategories = categoryRepository.findUserCategories(userId);
        boolean duplicate = existingCategories.stream()
                .anyMatch(c -> c.type().equals(type) && c.name().equalsIgnoreCase(name));
        if (duplicate) {
            throw conflict("Category with this name and type already exists");
        }

        if (makeDefault && existingCategories.stream().anyMatch(c -> c.defaultCategory() && "EXPENSE".equals(c.type()))) {
            categoryRepository.clearDefaultExpenseCategory(userId);
        }

        final long categoryId;
        try {
            categoryId = categoryRepository.insertUserCategory(userId, name, type, iconKey, colorHex, makeDefault);
        } catch (DuplicateKeyException ex) {
            throw conflict("Category with this name and type already exists");
        }

        return categoryRepository.findByIdAndUserId(categoryId, userId)
                .map(CategoryService::toResponse)
                .orElseThrow(() -> new IllegalStateException("Created category could not be read back"));
    }

    @Transactional
    public CategoryResponse updateForSubject(String subject, long categoryId, UpdateCategoryRequest request) {
        long userId = userResolver.resolveUserId(subject);
        if (categoryId <= 0) {
            throw notFound();
        }
        if (request == null) {
            throw badRequest("Category is required");
        }

        String type = normalizeType(request.type());
        String name = normalizeName(request.name());
        String iconKey = normalizeIconKey(request.iconKey());
        String colorHex = normalizeColorHex(request.colorHex());

        if (Boolean.TRUE.equals(request.defaultCategory()) && !"EXPENSE".equals(type)) {
            throw badRequest("Only EXPENSE categories can be set as default");
        }

        if (!categoryRepository.lockUser(userId)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
        }

        var userCategories = categoryRepository.findUserCategories(userId);
        CategoryRow existing = categoryRepository.findByIdForUpdate(categoryId)
                .orElseThrow(CategoryService::notFound);

        if (existing.userId() == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "System categories cannot be modified");
        }
        if (!existing.userId().equals(userId)) {
            throw notFound();
        }

        if (!existing.active() && Boolean.TRUE.equals(request.defaultCategory())) {
            throw badRequest("Archived category cannot be set as default");
        }

        boolean identityChanged = !existing.name().equals(name) || !existing.type().equals(type);
        if (identityChanged && categoryRepository.isReferencedByActiveTransactions(categoryId, userId)) {
            throw conflict("Category is referenced by transactions; name and type cannot be changed");
        }

        boolean duplicate = userCategories.stream()
                .anyMatch(c -> c.categoryId() != categoryId
                        && c.type().equals(type)
                        && c.name().equalsIgnoreCase(name));
        if (duplicate) {
            throw conflict("Category with this name and type already exists");
        }

        if (existing.active() && !existing.type().equals(type)) {
            int remainingOldType = categoryRepository.countOtherActiveVisibleCategories(
                    userId, existing.type(), categoryId);
            if (remainingOldType <= 0) {
                throw conflict("At least one active category must remain for this type");
            }
        }

        boolean desiredDefault;
        if (!"EXPENSE".equals(type) || !existing.active()) {
            desiredDefault = false;
        } else if (request.defaultCategory() != null) {
            desiredDefault = request.defaultCategory();
        } else {
            desiredDefault = existing.defaultCategory();
        }

        if (desiredDefault) {
            if (userCategories.stream().anyMatch(c -> c.categoryId() != categoryId && c.defaultCategory() && "EXPENSE".equals(c.type()))) {
                categoryRepository.clearDefaultExpenseCategoryExcept(userId, categoryId);
            }
        } else if (existing.defaultCategory()) {
            var fallback = categoryRepository.findFirstOtherActiveUserExpenseCategory(userId, categoryId);
            if (fallback.isPresent()) {
                categoryRepository.setDefaultCategory(fallback.get(), userId, true);
            } else if (!categoryRepository.existsActiveSystemDefaultExpense()) {
                throw conflict("At least one default expense category must remain");
            }
        }

        try {
            int updated = categoryRepository.updateUserCategory(
                    categoryId, userId, name, type, iconKey, colorHex, desiredDefault);
            if (updated != 1) {
                throw notFound();
            }
        } catch (DuplicateKeyException ex) {
            throw conflict("Category with this name and type already exists");
        }

        return categoryRepository.findByIdAndUserId(categoryId, userId)
                .map(CategoryService::toResponse)
                .orElseThrow(() -> new IllegalStateException("Updated category could not be read back"));
    }

    @Transactional
    public CategoryResponse archiveForSubject(String subject, long categoryId, ArchiveCategoryRequest request) {
        long userId = userResolver.resolveUserId(subject);
        if (categoryId <= 0) {
            throw notFound();
        }
        if (request == null || request.archived() == null) {
            throw badRequest("Archived flag is required");
        }

        if (!categoryRepository.lockUser(userId)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
        }

        CategoryRow existing = categoryRepository.findByIdForUpdate(categoryId)
                .orElseThrow(CategoryService::notFound);

        if (existing.userId() == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "System categories cannot be modified");
        }
        if (!existing.userId().equals(userId)) {
            throw notFound();
        }

        boolean targetArchived = request.archived();
        if (targetArchived && existing.active()) {
            int remaining = categoryRepository.countOtherActiveVisibleCategories(
                    userId, existing.type(), categoryId);
            if (remaining <= 0) {
                throw conflict("At least one active category must remain for this type");
            }
            if (existing.defaultCategory() && "EXPENSE".equals(existing.type())) {
                categoryRepository.findFirstOtherActiveUserExpenseCategory(userId, categoryId)
                        .ifPresent(fallbackId -> categoryRepository.setDefaultCategory(fallbackId, userId, true));
            }
            int updated = categoryRepository.updateArchiveState(categoryId, userId, false, false);
            if (updated != 1) {
                throw notFound();
            }
        } else if (!targetArchived && !existing.active()) {
            int updated = categoryRepository.updateArchiveState(categoryId, userId, true, existing.defaultCategory());
            if (updated != 1) {
                throw notFound();
            }
        }

        return categoryRepository.findByIdAndUserId(categoryId, userId)
                .map(CategoryService::toResponse)
                .orElseThrow(() -> new IllegalStateException("Archived category could not be read back"));
    }

    static CategoryResponse toResponse(CategoryRow row) {
        boolean system = row.userId() == null;
        return new CategoryResponse(
                row.categoryId(),
                system ? "SYSTEM" : "USER",
                system,
                row.name(),
                row.type(),
                row.iconKey(),
                row.colorHex(),
                row.defaultCategory(),
                row.active(),
                !row.active()
        );
    }

    private static String normalizeType(String type) {
        if (!"INCOME".equals(type) && !"EXPENSE".equals(type)) {
            throw badRequest("Invalid category type");
        }
        return type;
    }

    private static String normalizeName(String name) {
        if (name == null) {
            throw badRequest("Category name is required");
        }
        String stripped = name.strip();
        if (stripped.isEmpty() || stripped.length() > 80) {
            throw badRequest("Category name must contain 1 to 80 characters");
        }
        return stripped;
    }

    private static String normalizeIconKey(String iconKey) {
        if (iconKey == null) {
            return null;
        }
        String stripped = iconKey.strip();
        if (stripped.isEmpty() || stripped.length() > 80) {
            throw badRequest("Icon key must contain 1 to 80 characters");
        }
        return stripped;
    }

    private static String normalizeColorHex(String colorHex) {
        if (colorHex == null) {
            return null;
        }
        String stripped = colorHex.strip();
        if (!HEX_COLOR.matcher(stripped).matches()) {
            throw badRequest("Color hex must match #RRGGBB");
        }
        return stripped.toUpperCase(Locale.ROOT);
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    private static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Category not found");
    }
}
