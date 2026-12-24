# Auth rate limiting (BACKEND-02B1)

POST login and register have independent fixed windows per connection IP. Every request
that reaches the controller mapping counts, including invalid payloads and failed credentials.
Defaults: login 10, register 5, window 60 seconds, maximum 10000 (IP, operation) entries.
Configure moneylens.auth.rate-limit.login-limit, register-limit, window (1s..1d),
and max-entries in application properties or their Spring environment variable equivalents.
Invalid configuration fails startup.

Over-limit responses are HTTP 429 with JSON status/error and Retry-After in rounded-up
seconds. Rejected attempts do not extend the window. Existing success/error handling
is unchanged below the limit; other controller methods are unaffected.

State is synchronized across requests within one JVM, bounded by max-entries, and
expired entries are removed lazily on the next auth attempt. When full, new keys receive
429 until the earliest entry expires; live counters are never evicted to admit new keys.
No database access is added.

Only request.getRemoteAddr() is used. Forwarded/X-Forwarded-For are ignored and
server.forward-headers-strategy=none is required. Do not configure a container
RemoteIpValve or forwarded-header filter until trusted proxy handling is implemented.
Behind a proxy all clients currently share that proxy's IP allowance.

Limits are LOCAL TO EACH INSTANCE and reset on restart. With N instances the effective
allowance can reach N times the limit. Use a gateway or shared atomic store before
requiring a global multi-instance limit. Clients sharing NAT also share an allowance.
Fixed windows may permit two windows' allowance around a boundary.
