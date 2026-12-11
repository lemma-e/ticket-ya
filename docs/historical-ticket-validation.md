# Original S03-08 — Historical ticket validation

## Policy

Admission requires an existing confirmed purchase. Missing purchase references
are rejected with HTTP 409 before remote event validation or ticket mutation.
The event scope, refund and used-ticket checks, and transactional row lock remain
in effect. This applies to administrators and assigned access operators alike.

The historical issuance path could create tickets without an associated purchase.
A local read-only aggregate diagnostic found no such tickets in the examined
installation. This does not establish the provenance of every possible restored
or imported database. Legacy tickets are retained, but require reconciliation
before admission. Do not invent purchases or delete records to make them pass.

No schema migration, reporting or refund policy change is included. Before
rolling out on another installation, assess legacy tickets and agree on a
reconciliation policy if needed.

## Validation

The RED tests reproduced two HTTP 200 responses (expected 409), with tickets
marked as used; four control cases passed, with no errors or skips. The tests
are retained unchanged. Existing scan fixtures now supply confirmed purchases
where the event validation is being exercised. PostgreSQL integration cases
cover rejection and unchanged persisted state for both authorized roles.
GREEN: 6/6 targeted cases; ordinary regression: 321/321 Ticket and 20/20
shared-library tests (341 total). PostgreSQL integration: 14/14, including
both missing-purchase cases and concurrent admission. Total: 355 distinct
GREEN and integration tests passed, with zero failures, errors or skips.
The synthetic PostgreSQL container was removed; existing development
containers and data were not modified. The ordinary and integration results
are scoped to this intervention, not a new full backend regression.

The original finding S03-08 is distinct from the historical PR #32, whose
reservation quota implementation contributes to original finding S03-14.
