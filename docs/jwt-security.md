# JWT authentication hardening (S03-04)

## Threat and scope

Previously, all five applications received the same HS256 secret, and the
issuer did not include an audience. A compromised validator could therefore
produce tokens accepted by the other services. This is a design risk, not
evidence of an actual incident.

The RED suite ran 147 tests: 76 assertion failures, 71 passed, no errors or
skips. All five decoders accepted the same 15 invalid claim scenarios; the
issuer also failed the audience check. Existing signature, issuer and temporal
negative cases passed. The first RED attempt had a test compilation typo
(a missing BiConsumer argument), fixed before recording these results.

## Token contract

Cliente alone signs tokens using RS256. All applications verify using the
public key and the shared security-common profile.

- Header: RS256, explicit JWT type, key ID (base64url SHA-256 of X.509 public key).
- Issuer: ticketya; exact audience: ticketya-api (one logical API).
- Mandatory nonblank subject; one role string (CLIENTE, ORGANIZADOR,
  ADMINISTRADOR or PERSONAL_ACCESO).
- Mandatory iat and exp; expiry after issuance; maximum lifetime one hour.
  Allow up to 60 seconds of clock skew. Validate nbf when present.
- Raw mandatory claims are checked before Spring's normal claim conversion.
- Invalid, expired or wrong-scope tokens are rejected as unauthenticated.
  A valid token still requires role and ownership checks in the destination.
- No change to login JSON, Authorization: Bearer transport or internal key.

This is a local JWT profile, not OAuth 2.0 Authorization Server or OIDC.
The shared module contains verification only. Synthetic keys used by tests
are generated at runtime and the fixture JAR has test scope.

References: OWASP API2:2023, ASVS 5.0.0 V9, RFC 8725.

## Generate keys and configure

From the repository root with a JDK (17+), choose a NEW directory outside
the repository and Docker build contexts:

```powershell
java scripts/security/GenerateJwtKeys.java ../ticketya-keys
```

The generator creates an RSA 3072-bit pair in PEM files (private PKCS#8,
public X.509). It refuses to overwrite an existing directory. Keep the
directory in user-controlled storage. On Windows, verify that only the
operator and authorized system accounts can read the directory/private file;
restrict inherited ACLs if necessary before use. On POSIX the generator sets
the directory to owner-only and the private file to owner read/write.
Do not print or commit keys. Do not copy the private file into build contexts.

Compose defaults to ../ticketya-keys; optionally set TICKETYA_JWT_KEY_DIR in
.env to the external directory (use a quoted absolute path with forward
slashes on Windows). Retire the legacy TICKETYA_JWT_SECRET variable after
successful cutover. The new code does not use it.

For direct local/IDE execution, supply TICKETYA_JWT_PUBLIC_KEY_FILE as the
absolute public PEM path in every service. Only Cliente additionally needs
TICKETYA_JWT_PRIVATE_KEY_FILE pointing at the private PEM. Other existing
configuration remains necessary. Missing or invalid files cause startup
failure; Cliente also verifies that its private key matches the public one.

Compose grants the private file only to Cliente and the public file to all five
applications via file-backed secrets. This is access separation within the
local stack, not a vault or encryption-at-rest solution. Anyone controlling
the Docker host remains trusted.

Build and inspect the configuration without printing resolved secrets:

```powershell
docker compose --profile apps config --quiet
docker compose --profile apps build cliente evento lugar ticket gateway
```

Use the backend reactor for tests, including targeted test selections. For
standalone Maven builds install security-common first (normal and
test-fixture artifacts); do not use maven.test.skip=true when installing it.

## Migration and rotation

1. Create a new key directory, verify access, preserve previous configuration
   securely for rollback. Use independent synthetic keys for test rehearsals.
2. Build all five images before switching. Verify in an isolated Compose
   project with synthetic data and separate ports/volumes.
3. Schedule a coordinated stop/recreate of the five application containers
   only; keep existing DB and cache volumes. Update issuer and all validators
   together. No dual HS256/RS256 acceptance.
4. Check readiness, authenticate and verify access in all services. Previous
   HS256 sessions must receive 401; users must sign in again.
5. Check that non-issuer containers have no private key mount or old JWT
   secret environment entry. Retire old secret material once rollback is
   no longer needed.

Routine rotation: generate a fresh pair in a new external directory, update
TICKETYA_JWT_KEY_DIR, build/validate if needed, and recreate all five apps
together. This invalidates existing sessions. Do not overwrite live key files.
If deployment fails, restore the previous known-good application images and
matching configuration as a coordinated set. Never roll back to a compromised
key; use a fresh pair instead. This change does not alter database schemas.
No automatic restart/mutation of databases or volumes is part of this change.

Residual risks: bearer-token theft, revocation before expiry, compromised
issuer or Docker host, and zero-downtime key rotation. The audience represents
one logical API and does not replace per-service authorization. The internal
service credential and Angular token storage are separate findings.

## Verification evidence (S03-04)

The local Windows/Docker Desktop rehearsal and coordinated cutover were
completed with synthetic portfolio data.

| Verification | Result |
| --- | --- |
| RED claim-policy suite | 147 cases, 76 expected assertion failures, 71 passed; no errors or skips |
| GREEN JWT-specific checks | 183/183 passed |
| GREEN directed regression | 380/380 passed (includes the 183 JWT-specific checks) |
| Full ordinary backend suite | 698/698 passed |
| Full integration suite | 73/73 passed |
| Non-overlapping full backend total | 771/771 passed, no failures, errors or skips |
| Docker rehearsal | Five application images built and tested in an isolated project |
| Runtime authentication | Four roles authenticated; RS256 headers and claims verified |
| Runtime invalid-token rejection | 15/15: anonymous, synthetic HS256 and altered signature across five validators |
| Live local cutover | All five verified images activated; previous valid HS256 session rejected with HTTP 401 |
| Persistence | Four PostgreSQL dumps generated, archive catalogs checked and SHA-256 hashes recorded |
| Post-cutover data checks | Selected counts in nine tables and all four Flyway histories unchanged |

The deployed local stack kept the existing PostgreSQL, MongoDB, Redis and
Mailpit containers, as well as the frontend container. All four destination
services accepted the new JWT for the tested requests; frontend and public
routes remained available after the coordinated restart. The private key
mount is restricted to Cliente; the obsolete HS256 variable is absent from
the active application environments and local .env.

The old images and configuration are retained in a protected local rollback
location. Demo reseeding and Flyway adoption are disabled during the
transition; no migrations or persistent volumes were changed. Backup catalog
and hash validation is not a full restore rehearsal, and selected row counts
do not constitute a complete data equivalence proof.

Operational rehearsal adjustments: only Gateway has Actuator, so readiness
for the other applications uses their HTTP routes. Windows PowerShell JSON
array handling was corrected before comparing runtime environment variables;
all strict prechecks passed afterward. These were procedural issues, not
backend defects or relaxed security controls.

No public deployment or OWASP certification is implied by these results.
