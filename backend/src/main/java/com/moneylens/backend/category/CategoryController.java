package com.moneylens.backend.category;

import com.moneylens.backend.category.dto.ArchiveCategoryRequest;
import com.moneylens.backend.category.dto.CategoryResponse;
import com.moneylens.backend.category.dto.CreateCategoryRequest;
import com.moneylens.backend.category.dto.UpdateCategoryRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/finance/categories")
public class CategoryController {

    private final CategoryService categoryService;

    public CategoryController(CategoryService categoryService) {
        this.categoryService = categoryService;
    }

    @GetMapping
    public List<CategoryResponse> list(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(name = "type", required = false) String type,
            @RequestParam(name = "includeArchived", defaultValue = "true") boolean includeArchived
    ) {
        return categoryService.listForSubject(requireSubject(jwt), type, includeArchived);
    }

    @PostMapping
    public ResponseEntity<CategoryResponse> create(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CreateCategoryRequest request
    ) {
        CategoryResponse created = categoryService.createForSubject(requireSubject(jwt), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PutMapping("/{categoryId}")
    public CategoryResponse update(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("categoryId") long categoryId,
            @Valid @RequestBody UpdateCategoryRequest request
    ) {
        return categoryService.updateForSubject(requireSubject(jwt), categoryId, request);
    }

    @PatchMapping("/{categoryId}/archive")
    public CategoryResponse archive(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("categoryId") long categoryId,
            @Valid @RequestBody ArchiveCategoryRequest request
    ) {
        return categoryService.archiveForSubject(requireSubject(jwt), categoryId, request);
    }

    private static String requireSubject(Jwt jwt) {
        if (jwt == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
        }
        return jwt.getSubject();
    }
}
