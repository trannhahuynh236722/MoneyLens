# BACKEND-02B2: Auth input security

Login and register use email <=150 UTF-16 code units and passwords <=72 UTF-8 bytes
(BCrypt's input boundary). The existing minimum of 8 UTF-16 code units applies only to
registration. Login accepts any nonblank password within the byte limit for credential
verification: an incorrect short password returns 401, while blank input returns 400.
Passwords are not trimmed, normalized, or truncated. Unicode is accepted within both limits.
The service also rejects passwords over 72 bytes before DB/BCrypt access.

Auth request bodies are capped at 8192 bytes before JSON deserialization, including
unknown fields and whitespace. Declared oversized bodies are rejected without reading;
unknown/chunked lengths read at most 8193 bytes. This is a 400 validation error.
The existing rate limiter runs first, so rejected bodies/validation still consume attempts
and an exhausted allowance still returns the existing 429 with Retry-After.

Auth errors retain the status contract (400, 401, 409, 429). MVC error responses expose
only timestamp, status, generic HTTP error, and a fixed auth path; unexpected failures
return generic 500. No exception message, rejected field, SQL, trace, hash, or token
is serialized. Successful responses are unchanged. Fallback server error details are disabled,
including client trace/message query parameters.

Limits here bound application body buffering, not ingress bandwidth or slow uploads.
Production proxy/container timeouts and header limits remain deployment concerns.
Rate limiting remains per JVM with its existing multi-instance limitations.
