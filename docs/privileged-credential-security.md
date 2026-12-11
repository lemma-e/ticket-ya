# Privileged credential security (S03-10)

## Scope and policy

The three configured privileged identities previously compared submitted passwords
against plaintext configuration. The RED suite reproduced 12 expected failures
in 22 cases: actual BCrypt passwords were denied and literal configured hashes,
malformed hashes and plaintext values were accepted for all three roles.

Cliente now resolves the configured identity before checking credentials and
performs one BCrypt verification per admitted attempt. For ADMINISTRADOR,
ORGANIZADOR and PERSONAL_ACCESO, only canonical BCrypt $2a$, $2b$ or $2y$
hashes with cost 10 through 12 are accepted. Empty, malformed, plaintext and
out-of-policy hashes use dummy verification and cannot authenticate. The hash
itself is never accepted as the privileged password. Passwords exceeding 72
UTF-8 bytes are denied without truncation. Configured privileged IDs are
reserved: no fallback to a customer with the same ID; duplicate configured
IDs deny all roles for that ID. Customer BCrypt policy remains unchanged.

Redis admission checks precede repository access, BCrypt and JWT issuance.
The generic 401, 429 Retry-After, 503, no-store and RS256 contracts remain.
One BCrypt operation is a structural property, not a constant-time guarantee.
No schema, dependency, customer hash, or frontend changes are required.

## Configuration and migration (not automatic)

| Old variable (not read by new Cliente) | New variable |
| --- | --- |
| TICKETYA_ADMIN_PASSWORD | TICKETYA_ADMIN_PASSWORD_HASH |
| TICKETYA_ORGANIZADOR_PASSWORD | TICKETYA_ORGANIZADOR_PASSWORD_HASH |
| TICKETYA_ACCESO_PASSWORD | TICKETYA_ACCESO_PASSWORD_HASH |

Keep the existing ID variables. Select three distinct identifiers; check for
collisions with existing customer IDs before deployment. An absent hash disables
that privileged login, not the customer service. There is no plaintext fallback.
For `.env` files read by Compose, use single quotes around each BCrypt value
so `$` characters are literal. Do not commit hashes or pass plaintext passwords
as command-line arguments. Generate hashes locally with a trusted BCrypt encoder
using a hidden interactive password prompt, cost 10 (the existing encoder's
normal cost) or 11–12 after capacity evaluation. Use unique strong passwords.

Do not start a rebuilt Cliente against an old `.env` expecting privileged access.
Perform a separate coordinated cutover: securely back up configuration, generate
and verify the three hashes locally, replace the old variables, validate Compose
without printing expanded configuration, rebuild only the intended service,
verify the three roles and customer login, and securely retire plaintext backups
when no longer needed. Keep rollback restricted and temporary. Existing RS256
JWTs retain their lifetime; this change is not token revocation. Existing running
containers are not changed by a code merge.

## Verification plan and limitations

RED: 22 tests, 12 expected failures, no errors/skips (Windows, commit
7f24c3dc0cade826a3aeecab294cfba490989877). GREEN must revalidate those tests,
real BCrypt and RS256 role tests, Spring property binding, hash cost/format,
identity collisions, byte boundaries and Redis admission including real BCrypt
with isolated Redis. Run complete ordinary/integration regressions afterward.
Production configuration migration and a Compose HTTP rehearsal are separate
from unit/integration evidence. Hashes remain sensitive offline attack targets;
protect environment and Docker access. BCrypt is retained for compatibility,
not as a claim of certification or the best algorithm for a new system.

Reference: OWASP API2:2023 Broken Authentication and OWASP Password Storage
Cheat Sheet (https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html).

## Measured validation and local cutover evidence

Executed by the developer in Windows PowerShell and Docker Desktop against
base `7f24c3dc0cade826a3aeecab294cfba490989877` and the reviewed S03-10 changes.

- RED: 22 tests, 12 predicted assertion failures, 10 passed; no errors/skips.
- GREEN: 82/82 directed tests, including 18/18 real Redis integration tests.
- Full regression: 980 ordinary + 152 integration = 1,132 unique backend
  tests, all passed with no failures, errors or skipped tests. This is 37
  additional tests compared with S03-09; directed runs are not counted twice.
- Docker Compose configuration passed; isolated regression resources removed.
  Frontend unchanged and not retested for this finding.
- Isolated HTTP rehearsal: Cliente, Gateway, PostgreSQL, MongoDB, Redis and
  Mailpit; two images built. Verified real customer registration and login,
  all three privileged logins and RS256 claims, role authorization, rejection
  of literal hashes and wrong passwords, shared Redis admission budget (429
  and Retry-After), TTL recovery, unavailable Redis (503), and validity of an
  already issued JWT. Recreated Cliente with invalid privileged configuration:
  old plaintext variable alone and plaintext in a hash variable were denied,
  while administrator and persisted customer access remained functional.
  Synthetic containers, network and volumes were removed.
- Local cutover preflight: three distinct existing privileged credentials were
  converted to BCrypt cost 10 and checked locally. No customer ID collisions;
  one existing customer and two successful Flyway migrations. Private custom
  format PostgreSQL backup created and archive index validated; no database
  restore performed. Candidate image built separately and prior image retained.
- Local activation V2: all three exact hashes and existing RSA material verified
  in Cliente; no legacy plaintext credential variables in the new container
  configuration. Gateway readiness checked before login. All three privileged
  roles logged in with HTTP 200 and expected RS256 claims; profile authorization
  returned 200 for administrator and 403 for organizer/access personnel.
- The customer table and Flyway history matched the original backup before and
  after activation by in-memory COPY comparisons, counts and fingerprints.
  Existing volumes and historical containers were preserved. The local `.env`
  was migrated, the prior image retained for rollback, and services returned
  to their initial stopped state. Other microservices were not rebuilt.

The local cutover verifies privileged logins through Gateway, not a fresh
full-stack deployment. Customer login was verified in the isolated rehearsal,
not with the existing customer's real password in the local cutover. No
production certification, token revocation or plaintext-backup retirement is
claimed. Private configuration, hashes, keys, backup contents and logs are
excluded from version control and must not be shared.

## Engineering continuity and migration incidents

Retain these notes for the Phase 3 final handoff.

- Source access: the remote review environment remained unavailable after
  S03-09. A reviewed tracked-source archive, `S03-10-SOURCE.zip`, was supplied
  from the exact base commit above (SHA256
  `d50494a062da63111323fecf39201aa32025812c50739020851d58d9f8788cd6`).
  Unlike the S03-09 archive, it included the relevant Maven POMs, Spring
  resources and Compose/template configuration. This restored review context
  without evidence of lost commits or application data. The CRLF/LF-only
  normalization and safe Docker cleanup controls from S03-09 passed GREEN
  and regression without requiring another correction.
- Preparation V1 stopped because an historical rehearsal container shared
  Cliente's Compose project/service labels. V2 selected the exact canonical
  container and verified its ID, image, labels and stopped state. Preflight
  confirmed that Compose itself selected only the canonical Cliente. The
  historical container was not removed.
- Preparation V2 rejected the serialized Compose hash representation. V3
  accepted only the exact expected value or its fully dollar-escaped form;
  all three were observed in escaped form. Actual literal values were then
  independently checked inside the activated container. The active `.env`
  was not changed by the failed preparation attempts.
- Activation V1 failed in the login/JWT validation stage after the candidate
  container configuration had passed. The previous `.env` and image were
  restored, and Cliente was left stopped. The exact initial HTTP failure was
  not captured; missing explicit readiness is a plausible cause, not a
  proven root cause. V2 added readiness probes, sanitized per-role HTTP/claim
  diagnostics, revalidation of the canonical container after its ID changed
  during rollback, and comparisons against the original database backup.
  V2 passed all three role checks and the before/after data comparisons.
- Keep the successful manifests and rollback materials privately until the
  retention decision is made. Failed preparation directories and historical
  containers remain candidates for a separate controlled cleanup; some
  backups contain legacy plaintext credentials. Do not prune volumes or
  delete rollback materials indiscriminately. Do not restore database backups
  automatically in response to a configuration or image failure.

## Provisioning follow-up

See [Privileged password provisioning](privileged-password-provisioning.md) for
the offline operator tool and residual password policy. Runtime authentication
and the previous BCrypt migration remain unchanged.
