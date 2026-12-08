# Lugar creation boundary (S03-06)

## Finding and evidence

The administrative `POST /lugares` and `POST /lugares/sectores` endpoints
bound HTTP bodies directly to JPA entities. Lugar accepted a caller-supplied
identifier and passed it to save. Sector rejected non-null sector identifiers,
and reset general-sector counters, but accepted numeric-sector counters and
a complete nested Lugar entity. That is excessive writable property exposure
even when the request requires ADMINISTRADOR. No anonymous or non-admin
access bypass was demonstrated. The nested association had no cascade;
the finding does not assert that arbitrary nested fields were persisted in
the referenced Place row.

Original RED: 44 requests, 26 expected assertion failures, 18 passes,
zero errors or skips. MVC routing, real RS256 JWT decoding and the production
Lugar service were exercised with repository doubles. This established
the HTTP and service boundary behavior, not database-side modification.

## Correction

- Dedicated CrearLugarRequest and CrearSectorRequest allow only explicitly
  configured creation properties. A local Jackson any-setter rejects
  undeclared properties, including null-valued IDs/counters and undeclared
  nested Lugar properties. Global JSON settings are unchanged.
- LugarService builds fresh JPA entities rather than persisting HTTP input
  entities. IDs remain persistence-generated. Both sector types start with
  zero reserved and sold counters.
- Sector creation requires a positive ID of an existing Lugar and loads
  that record inside the transaction. JSON's existing nested lugar.id
  shape and integer-string IDs remain supported. Fractional numbers,
  booleans, out-of-range IDs and invalid references are rejected.
- The original sector mode, price precision, and general-sector
  configuration rules are preserved. A numbered sector can still omit
  its type or have an unconfigured price. Existing legitimate responses,
  the PATCH city operation and all ADMINISTRADOR restrictions remain.
- The OpenAPI input schemas are separate from output schemas and disallow
  extra properties. Stale ORGANIZADOR metadata for admin-only Lugar
  operations was corrected to match the existing implementation.

The contract is intentionally stricter: clients that formerly sent IDs,
counters, unrelated fields or an unresolvable venue reference now receive
HTTP 400. Existing Postman create examples use only the permitted input
fields. No frontend code, Flyway migration, schema or dependency change
is required.

## Verification plan

- Keep the RED suite as a security regression, including real RS256 roles,
  both sector types, prohibited top-level and nested properties, and
  positive requests. Add strict reference-type and legacy mode/price checks.
- Revalidate SectorMonetarioTest and the full ordinary backend suite.
- Use LugarMassAssignmentPersistenceIT with a new disposable PostgreSQL
  database named ticketya_security_lugar_test. The default test port is 5439
  (override with -Dticketya.lugar-security-test.port). Never use main-stack
  databases. Tests assert actual committed row contents, row counts,
  generated IDs and server-owned counters; only synthetic fixtures are
  cleaned up. Flyway remains enabled and Hibernate uses validate.
- Check the backend and integration regressions independently; do not add
  directed runs to the totals from the full suites.

## Verification evidence (S03-06)

Validation completed on Windows using synthetic data and independent test
infrastructure. The final regression ran from base commit 60ec716 with
the S03-06 working-tree changes applied.

| Verification | Result |
| --- | --- |
| Original RED | 44 tests: 26 expected assertion failures, 18 passes, no errors or skips |
| Expanded HTTP and service security regression | 49/49 passed |
| Real PostgreSQL persistence integration | 14/14 passed |
| Directed monetary regression | 5/5 passed |
| Directed GREEN total | 68/68 passed |
| Ordinary backend regression | 767/767 passed |
| Integration regression | 104/104 passed |
| Non-overlapping backend total | 871/871 passed; no failures, errors or skips |
| Docker Compose configuration | Passed (exit code 0) |
| Git diff check | Passed |

The directed tests are included in the complete backend totals, not added
to them. Compared with the S03-05 baseline (718 ordinary and 90 integration
tests), this adds 49 ordinary and 14 integration cases.

| Module | Ordinary | Integration |
| --- | ---: | ---: |
| http-common | 14 | 0 |
| security-common | 6 | 0 |
| cliente-service | 115 | 42 |
| evento-service | 163 | 11 |
| lugar-service | 155 | 22 |
| ticket-service | 257 | 29 |
| api-gateway | 57 | 0 |
| Total | 767 | 104 |

The PostgreSQL integration tests exercised the configured request boundary
with committed synthetic rows, verified generated IDs and zero initial
counters, checked original row contents and table counts after rejected
requests, and preserved valid creation and city updates. This is a
Spring Boot integration test with MockMvc and a real database; it is not
a deployed Gateway-to-service HTTP end-to-end rehearsal.

The directed run used a new PostgreSQL container with a dynamically assigned
loopback port. The complete regression used four disposable PostgreSQL
instances, 16 synthetic application/test databases, MongoDB and Redis.
An initial infrastructure precheck aborted before Maven ran because old
test containers had configured ports but no reported live bindings. The
revised precheck verified their configured bindings, image and retention
settings. All six temporary test containers were removed and all five
previously stopped test containers were restarted after the successful
regression. No existing test databases were deleted. The main application
stack was not redeployed; Compose was checked for configuration validity.

No frontend source was changed in S03-06. The last frontend regression
remains the S03-05 result of 68/68; Angular was not rerun for this finding.
No database migration or dependency update was required.

## Residual boundaries

This finding controls writable properties of these two creation endpoints.
It does not redesign all input validation, event ownership, authorization
of reservations, infrastructure, or protection against resource exhaustion.
The existing administrative permission to choose legitimate venue, event,
price and capacity configuration is preserved. Existing historical rows
are not rewritten. No certification or complete OWASP compliance is implied.

References:
- OWASP API3:2023: https://owasp.org/API-Security/editions/2023/en/0xa3-broken-object-property-level-authorization/
- OWASP Mass Assignment Cheat Sheet: https://cheatsheetseries.owasp.org/cheatsheets/Mass_Assignment_Cheat_Sheet.html
