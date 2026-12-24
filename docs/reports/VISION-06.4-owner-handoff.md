# VISION-06.4 Owner Handoff

**Status:** `VISION_06_4_BLOCKED`  
**Gemini Requests Dispatched:** `0`

---

## What Happened

1. **M2 Real-Path Dry-Run (`FAKE_QA`) Passed:** The full MoneyLens → Backend → `CloudPrivacySanitizer` → `FAKE_QA` → Review UI flow succeeded on Vivo V2022 (`c2c7dab2`) with APK `B48EC007...0F2A`.
2. **M3 Fail-Closed Hash Guard Blocked Dispatch (`0` Gemini Requests):**
   - When re-selecting the interactive crop ROI on `Chọn vùng sản phẩm` for the live `GEMINI` attempt, the touch-dragged box produced a `358x833px` (`~40 KB`) crop whose SHA-256 differed from the approved `34e8a92c...` (`47,133`-byte) crop hash.
   - The backend's fail-closed hash guard immediately rejected the request (`403 CROP_NOT_APPROVED_FOR_REAL_PROVIDER`) **before** touching the 1-shot budget or calling Gemini (`0` dispatches).
   - MoneyLens preserved the product photo and local OCR result on `Xem lại sản phẩm`.
3. **Authorization Closed:** The isolated 1-shot `GEMINI` backend has been stopped; Billing remains OFF and Production remains `DISABLED`.

---

## How to Unblock Cleanly (If You Want to Retry the 1-Shot Live Test)

Because interactive touch-drag ROI selection (`Chọn vùng sản phẩm`) varies by 1–2 pixels between drags, the cleanest way to avoid hash drift is to either:
- Approve a **full-image (`[0,0,1,1]`)** crop hash of `APP-LIVE-02-sanitized-preview.jpg` (which is already cropped cleanly to the Cocoon label) and add a one-tap *"Dùng toàn ảnh đã cắt"* / deterministic default ROI in `ReceiptReviewScreen`, **or**
- Keep the current build and capture the exact `crop_sha256` from a `FAKE_QA` run in the same session without re-dragging.
