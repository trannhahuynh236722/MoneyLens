# Category Preferences Migration Proposal (MVP-05D2A Follow-up)

Status: **Optional additive proposal only.** Not required for MVP-05D2A runtime APIs, which operate safely on the existing `categories` table without modifying `categories` DDL.

## Why This Additive Proposal Exists

In the existing `categories` table:
- System categories have `user_id IS NULL`.
- Mutating `is_default`, `is_active`, `icon_key`, or `color_hex` on a `user_id IS NULL` row would affect all users globally.
- Therefore, MVP-05D2A returns `403 Forbidden` when a user attempts to update or archive a system category, and restricts `is_default = 1` mutations to user-owned `EXPENSE` categories (`user_id = :currentUserId`).

If future product requirements allow a user to:
1. Select a **system** `EXPENSE` category as their personal default expense category, or
2. Hide/archive or override the icon/color of a **system** category for their own account only,

then `user_category_preferences` (see `user-category-preferences.up.sql.proposed`) provides an additive, backward-compatible way to store per-user overrides without touching global `categories` rows.

## Preflight & Rollback

1. Run `category-preferences.preflight.readonly.sql` in a read-only transaction to confirm `users.user_id` and `categories.category_id` are signed `BIGINT`, InnoDB, `utf8mb4_unicode_ci`, and `user_category_preferences` does not yet exist.
2. Take a verified database snapshot before applying `user-category-preferences.up.sql.proposed`.
3. Rollback (`user-category-preferences.down.sql.proposed`) drops only `user_category_preferences` without affecting `users`, `categories`, or `transactions`. Note that MariaDB 10.4 DDL commits implicitly.
