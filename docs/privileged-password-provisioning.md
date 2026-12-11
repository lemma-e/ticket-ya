# Privileged password provisioning — original S03-10 follow-up

PR #34 already hardened runtime BCrypt validation. This preventive follow-up
adds an offline operator tool in Cliente test sources, not an HTTP endpoint or
production dependency. It never reads or writes `.env`, starts Spring, rotates
credentials or connects to a database. It uses the tested Spring BCrypt encoder
with cost 10 (the existing accepted range remains 10–12).

New privileged passwords require at least 15 Unicode code points and at most
72 UTF-8 bytes. Empty/blank input, malformed Unicode and ISO control characters
are rejected. There is no truncation, trimming or normalization before hashing.
The small local list of common/expected passwords is checked after NFKC, case
folding via Locale.ROOT and stripping surrounding whitespace for comparison
only. A single repeated code point is also rejected. This is not a comprehensive leaked-password list or NIST compliance claim.
Use distinct randomly generated passwords or strong random passphrases; check
against a broader trusted offline blocklist where appropriate. Never reuse an
account identifier or a password used elsewhere. BCrypt's byte limit can prevent
long Unicode passwords; it is retained for compatibility rather than claiming
full NIST password-length support. See NIST SP 800-63B-4 and the OWASP Password
Storage Cheat Sheet for context.

## Local workflow (Windows PowerShell)

Run the ordinary Cliente reactor tests using the project's Maven installation
(`-f backend/pom.xml -pl cliente-service -am clean test --fail-at-end`).
Use a real terminal, not an IDE output pane or a transcript. The launcher uses
the exact crypto/logging jars reported by the successful provisioner test suite.

```powershell
& .\scripts\security\ProvisionPrivilegedPassword.ps1 -Mode generate
& .\scripts\security\ProvisionPrivilegedPassword.ps1 -Mode verify-existing
```

Generation prompts twice without echo and prints only the resulting BCrypt hash
for local use. Existing verification prompts for the password and configured
hash (without surrounding Compose quotes), both hidden, then prints only
ACCEPTED, POLICY_REJECTED or NOT_VERIFIED. Run separately for each of the three
privileged roles; report statuses only, never hashes, passwords or screenshots.
A failed verification is not an automatic rotation. A rejected existing password
requires a separately approved credential change and controlled cutover. If the
plaintext is unavailable, policy conformance cannot be established from the hash.
Never paste a secret into a shell command, chat, log or Git. The tool clears its
prompt arrays; Java/BCrypt may create temporary immutable strings or buffers,
so this is not a guarantee of complete memory erasure. Close the terminal and
handle the output as sensitive. See `privileged-credential-security.md` for
Compose quoting, backup protection, validation and rollback requirements.

## Validation

Preventive implementation: no artificial RED for a previously absent tool.
Unit tests cover code-point and UTF-8 boundaries, invalid text, blocklist
variants, confirmation, real BCrypt compatibility and existing-hash verification.
Ordinary regression passed: 237/237 Cliente (including 21 provisioner cases),
14/14 http-common and 6/6 security-common; total 257/257, zero failures,
errors or skips. Three synthetic interactive checks passed: blocklist rejection,
hash generation and verification.

Local operational validation: all three privileged credentials were rotated and
verified against the actual Compose configuration. Initial organizer HTTP 401
responses and subsequent offline checks showed a credential/configuration mismatch
for the organizer and access operator. Both were rotated together; activation was
resumed after a PowerShell native stderr interruption. Final verification used the
same password input for offline BCrypt and HTTP authentication. All three logins
returned HTTP 200 through Gateway, with RS256 tokens and expected roles. Protected
resource checks returned 404 for the administrator and 403 for the other roles.
Cliente used the existing image with the new configuration; all six involved
services were returned to their stopped state. No volumes were removed and no
other services were changed. No production source or schema changes were needed.

The local configuration and private rotation backups are not part of this commit.
Treat backups as sensitive and retain only as required by the rollback policy.
Other installations require their own controlled provisioning and verification.
The small local blocklist remains a limited preventive control, not a comprehensive
compromised-password screening service. No new full backend regression is claimed.
