# Login protection (S03-05)

## Threat and scope

The public `POST /clientes/login` endpoint previously had no admission budget
and skipped BCrypt when a customer did not exist or had no password hash.
The generic HTTP 401 response was already present. An attacker could submit
unlimited password guesses or exploit different authentication work.

## Design

- Cliente enforces both budgets before looking up a user, comparing credentials
  or signing a JWT. Direct requests and Gateway requests share the same policy.
- Redis 7 already exists in the stack. A single atomic Lua operation checks
  both counters and reserves one attempt from each only when both allow it.
- The first admitted attempt starts a fixed window. Subsequent admissions
  retain the existing TTL using Redis SET KEEPTTL; denials neither extend the
  window nor consume the global credential-check budget. Successes consume
  budget too, and do not clear counters. No database account is disabled.
- Counter names use the exact case-sensitive identifier's SHA-256 digest;
  Redis never stores submitted passwords, tokens or raw account identifiers.
  A digest is pseudonymous, not anonymous for predictable identifiers.
- The global budget is checked before reading or creating an account counter,
  bounding account-key creation. Both keys have TTLs; no scans are used
  during login. All instances must share the same Redis and configuration.
- A failed authentication for a non-existent, legacy or malformed-hash
  account performs BCrypt with a random dummy hash generated once at
  application startup. Dummy matches cannot authenticate an account.
  Privileged logins keep their existing role-selection contract and also
  execute a hash verification. Long customer passwords are not silently
  truncated beyond the BCrypt 72-byte boundary.
- Generic 401 responses are preserved. 429 responses include a positive
  integer Retry-After in seconds for the active limiting window. Redis
  failures and invalid counter states fail closed with a generic HTTP 503.
  Login responses use Cache-Control: no-store.

## Local configuration

| Environment variable | Default |
| --- | --- |
| TICKETYA_LOGIN_ACCOUNT_LIMIT | 5 |
| TICKETYA_LOGIN_ACCOUNT_WINDOW_SECONDS | 60 |
| TICKETYA_LOGIN_GLOBAL_LIMIT | 60 |
| TICKETYA_LOGIN_GLOBAL_WINDOW_SECONDS | 10 |

These are initial portfolio defaults, not OWASP-mandated thresholds.
Compose connects Cliente to the existing Redis using the service DNS name;
local JVM defaults are localhost:6379. No new database or migration is needed.
The test suite uses isolated Redis port 6380 (override via
`-Dticketya.cache-test.port`, never 6379) and unique expiring namespaces.
Production counters use `ticketya:login:v1:`.

## Verification plan

- Original RED: 21 cases, 14 expected assertion failures, 7 passes.
- In GREEN the original cases are split into LoginCredentialPolicyTest
  (isolated unit/controller tests) and LoginAbuseRedisIT (real Redis with
  synthetic credential dependencies). They are not counted twice.
- Test both budgets, shared state and concurrency across two independent
  connections, expiry without renewal, bounded key creation, generic errors,
  safe handling of Redis failures and absence of credential/JWT calls on denial.
- Revalidate the real BCrypt and RS256 role tests, Angular error feedback,
  full ordinary and integration suites, and isolated Docker login paths.

## Verification evidence (S03-05)

The final regression and isolated Docker HTTP rehearsal were completed on
Windows with synthetic accounts and independent test infrastructure.

| Verification | Result |
| --- | --- |
| Original RED | 21 tests: 14 expected assertion failures, 7 passes, no errors or skips |
| Directed GREEN | 48/48 passed, including 17 real Redis integration cases |
| Ordinary backend suite | 718/718 passed |
| Integration suite | 90/90 passed |
| Non-overlapping backend total | 808/808 passed; no failures, errors or skips |
| Angular regression | 68/68 passed across 31 test files |
| Frontend quality | Changed-file Prettier check, ESLint and production build passed |
| Docker Compose | Configuration validation passed |
| Isolated runtime rehearsal | Two application images built; six isolated services started successfully |

The directed suite is included in the full backend totals, rather than
added to them. The combined backend and frontend regression contains
876 successful test cases. The existing Angular stylesheet budget warnings
remain outside this finding's scope.

### HTTP rehearsal

- Two synthetic customer registrations returned HTTP 201. All four roles
  authenticated successfully and issued RS256 tokens with the expected
  subject, role, issuer and audience.
- A non-existent identity and five incorrect credential submissions for an
  existing identity returned the same generic HTTP 401 response. Requests
  alternated between Gateway and direct Cliente access.
- The sixth attempt was rejected even with correct credentials (HTTP 429);
  direct Cliente access was also rejected. Both responses included a
  positive Retry-After of 60 seconds. The script checked no-store and
  absence of a token field on rejected login responses.
- Another legitimate customer could authenticate and read their own profile
  via both Gateway and direct Cliente access.
- After waiting 62 seconds without modifying Redis, the limited customer
  authenticated again and its new JWT was accepted.
- Stopping only the isolated Redis instance caused valid login attempts via
  Gateway and direct Cliente to return HTTP 503. A previously issued JWT
  still authorized its owner's profile request. Restarting Redis restored
  successful login without a Cliente restart.
- Rate-limit concurrency, bounded key creation, the global admission
  budget, expiry and invalid counter states were also exercised by the
  automated Redis integration suite.

The isolated Compose project used a fresh RSA key pair, independent network,
two new named volumes and synthetic credentials. Only its HTTP ports were
published to loopback. Its six containers, network and two named volumes
were removed after the rehearsal; local logs were retained. Earlier test
containers were restored after a separate regression cleanup encountered
port conflicts. No existing test database or main-stack data was deleted.
The main application stack was not redeployed during this rehearsal.

These results establish the tested behavior; they do not prove constant-time
authentication, absence of all denial-of-service risks, or OWASP compliance.

## Residual risks and boundaries

A fixed window permits bursts around the window boundary. Per-account
throttling can temporarily deny legitimate users; distinct-account traffic
can exhaust the global budget. These limits need load testing and tuning
before a public deployment. Origin/IP-aware limits, proxy trust, generic
request-size limits and infrastructure protection are separate work.
Redis loss, restart or eviction can reset temporary budgets; availability,
authentication and ACL hardening remain infrastructure work. Login fails
closed when Redis is unavailable; existing JWTs retain their normal lifetime.

Dummy BCrypt reduces the main timing discrepancy, but database latency,
different legacy BCrypt costs and other observable effects mean it does not
prove constant-time authentication or total elimination of enumeration.
S03-05 did not redesign privileged password storage or registration.
S03-10 supersedes the privileged credential verification described above; see
[privileged credential security](privileged-credential-security.md). Review compatibility for any legacy credential that relied
on BCrypt truncation; no existing hashes are rewritten. No credentials are
logged or added to the repository.

References:
- OWASP Authentication Cheat Sheet: https://cheatsheetseries.owasp.org/cheatsheets/Authentication_Cheat_Sheet.html
- OWASP API2:2023: https://owasp.org/API-Security/editions/2023/en/0xa2-broken-authentication/
- Redis atomic rate limiting pattern: https://redis.io/docs/latest/commands/incr/
- Redis SET with KEEPTTL: https://redis.io/docs/latest/commands/set/
