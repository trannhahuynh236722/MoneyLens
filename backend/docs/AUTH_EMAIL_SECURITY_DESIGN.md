# MONEYLENS — Security Design Corrections & Principles (MVP-04B2)

## 1. Context & Purpose
During the MVP-04B1 survey and initial architecture design, several architectural principles were analyzed. Following deeper security scrutiny and threat modeling, this document records the formal security corrections and binding principles to be applied across MVP-04B2 through MVP-04B7.

---

## 2. Binding Security Corrections

### 2.1. Strict Prohibition of Automatic Google-to-Local Account Linking
* **Problem**: In MVP-04B1, it was considered that if a user signs in via Google and `email_verified=true`, and an existing LOCAL account shares the same email, the system might automatically link `google_id` to that account.
* **Vulnerability (Account Takeover Risk)**: While Google signs `email_verified=true`, automated linking without explicit user credential verification opens risks in compromised federated accounts, shared enterprise domain transitions, or accidental account conflation.
* **Binding Correction**:
  * NEVER automatically link a Google ID to an existing LOCAL account without an explicit re-authentication challenge (requiring the user's existing local password) or an explicit user confirmation step.
  * If an existing LOCAL account matches the Google email and is not yet linked, the backend must return a distinct status (e.g., `409 Conflict` or `ACCOUNT_EXISTS_LOCAL_AUTH_REQUIRED`), prompting the user to log in with their local password and explicitly link Google from their Account Security settings.

### 2.2. OTP Cryptographic Storage: Server-Side HMAC Pepper Key
* **Problem**: A 6-digit numeric OTP space has only $10^6$ ($1,000,000$) possibilities. If an OTP is stored using standard single-pass SHA-256 + salt, an attacker who obtains a read-only database dump can brute-force the entire space within milliseconds on commodity hardware.
* **Binding Correction**:
  * OTPs MUST NOT be stored as plain SHA-256 digests.
  * In MVP-04B3, OTP storage must employ `HMAC-SHA256` using a server-side secret key (pepper) that is not stored in the database, combined with a per-record salt.
  * Formula: `stored_hash = HMAC-SHA256(key = server_pepper, data = otp_code || record_salt)`.
  * Even if the database is compromised, the attacker cannot invert the OTP hashes without the server application key.

### 2.3. Accurate Session Revocation Contract in Legacy Mode vs. Session Mode
* **Problem**: MVP-04B1 discussed invalidating all sessions on password reset. However, when the backend runs in **Legacy Mode** (stateless JWT, 30-minute validity), access tokens are evaluated purely by cryptographic signature without database lookup.
* **Binding Correction**:
  * The system MUST NOT falsely claim that a password reset "immediately revokes all active JWT access tokens" when operating in Legacy Mode.
  * In Legacy Mode, old access tokens remain cryptographically valid until their 30-minute expiry (`exp`).
  * Instant token revocation requires **Session Mode** with per-request `auth_version` validation. Until Session Mode is approved and activated in production, documentation and API responses must accurately state that active device sessions will expire upon their natural token lifetime.

### 2.4. Explicit Impact of DDL/DML Rollbacks on Pending Flows
* **Problem**: Rolling back migrations or dropping transient tables (`pending_registrations`, `password_resets`) affects in-flight user flows.
* **Binding Correction**:
  * A database rollback (DOWN migration) of transient verification tables will purge all in-flight registration and password-reset attempts.
  * This is an acceptable operational trade-off because transient tables hold no permanent financial or user identity records, but operations runbooks must document that affected users will need to re-initiate their OTP requests after any rollback.

### 2.5. Registration Flow Termination: Return to Login Screen
* **Problem**: Auto-issuing a JWT immediately upon OTP verification in MVP-04B3 creates session creation coupling and complicates unauthenticated client boundaries.
* **Binding Correction**:
  * Upon successful registration OTP verification in MVP-04B3, the backend activates the user account (`account_status = 'ACTIVE'`) and returns a success response.
  * The Android app navigates the user back to `LoginScreen` with a pre-filled email and an informational notice: "Đăng ký thành công. Vui lòng đăng nhập bằng mật khẩu của bạn."
  * The user must explicitly perform their initial login to establish a session, ensuring clear UX boundaries and verification of user-entered credentials.
