# S03-09 — Event-scoped access control

## Scope and threat model

The public `POST /ticket/escanearQrcode` endpoint previously required the
`PERSONAL_ACCESO` or `ADMINISTRADOR` role, but did not restrict the access
operator to assigned events. A QR lookup also disclosed a distinct conflict
when the ticket belonged to another event. The RED authorization matrix
reproduced eight expected failures out of 19 tests (no errors or skips).
This is an object-level authorization boundary (OWASP API1:2023).

## Policy

- `ADMINISTRADOR` retains global access, subject to all ticket business rules.
- `PERSONAL_ACCESO` must have the exact JWT subject configured as the access
  operator and an explicit assignment for the requested event.
- All other roles, missing assignments and unknown operator identities are denied.
- The check runs in Ticket's method security before invoking the scan service.
  Neither request identity parameters nor internal headers grant assignments.
- The pessimistic write query selects by QR and event together. A missing QR and
  a QR from another event have the same HTTP 404 status and response body.
- The transactional row lock is retained to prevent simultaneous reuse.
- Used tickets, incompatible refund states, unconfirmed purchases and disabled
  events retain their existing rejection rules. At the time of S03-09, the
  historical null purchase exception remained unchanged. Original finding
  S03-08 now requires a confirmed purchase for admission; see
  [historical ticket validation](historical-ticket-validation.md).

## Configuration and rollout

The current application has one configured access-operator identity. Assignments
are controlled by the server and are not taken from a client-provided list.

```dotenv
# Existing identity used by Cliente at login; supply the same identity to Ticket.
TICKETYA_ACCESO_ID=<configured-access-operator-id>
# Comma-separated exact event IDs; an empty value denies all operator scans.
TICKETYA_ACCESO_EVENT_IDS=
```

The Spring properties `ticketya.acceso.id` and `ticketya.acceso.event-ids`
can also be supplied explicitly. Assignment entries are stripped of surrounding
whitespace, empty entries are ignored, and comparisons are case-sensitive.
No wildcard is implemented. `ADMINISTRADOR` is not limited by this configuration.

Before redeploying Ticket, set the allowed event IDs locally and ensure the
operator identity matches Cliente. A Compose environment change requires
recreating the Ticket container with the intended new image and existing
volumes; restarting an old container does not update its environment.
Never commit local `.env`, signing keys or logs. No database migration is needed.

This is a static policy suitable for the current single-operator model, not a
multi-operator assignment management system. Revocation or assignment changes
require updating configuration and recreating the service consistently across
instances. Dynamic management and operator audit history are future scope.

## Validation plan

- Preserve the original 19 RED authorization cases.
- Retain QR business rule regression tests, updating the cross-event expectation
  from conflict to not-found.
- Run PostgreSQL integration tests for authorized and unauthorized existing
  tickets, indistinguishable cross-event and missing QR responses, administrator
  access, refund and purchase checks, and simultaneous scans. The Event HTTP
  dependency and Redis are mocked; this is not a full-stack E2E test.
- The integration fixture requires an explicit synthetic loopback database and
  disposable password, and uses real Flyway, JPA and method security.
- Run the complete ordinary and integration regressions before closing the finding.
- Record measured GREEN and regression results after execution, not predictions.

## Measured validation results

- RED: 19 tests, 8 expected assertion failures, 11 passed; no errors or skips.
- GREEN: 96/96 directed tests, including 12/12 PostgreSQL integration tests.
- Ordinary backend regression: 944/944.
- Integration regression: 151/151.
- Total: 1,095 unique backend tests passed (31 more than S03-08).
  Directed runs are not counted again. No failures, errors or skipped tests.
- Verified one successful admission under concurrent scans, equivalent responses
  for a foreign-event QR and a missing QR, and no mutation of an existing ticket
  when the operator is not assigned to the requested event.
- Docker Compose configuration and Git diff validation passed. All temporary
  regression resources and the residual GREEN PostgreSQL container were removed.
- Frontend was unchanged and not retested. No full-stack E2E or rollout of this
  change to the main application stack was performed.

## Engineering continuity and validation incidents

Retain these notes in the Phase 3 final handoff.

- Source access: remote repository access from the review environment was
  unavailable during S03-09. The developer supplied `S03-09-SOURCE.zip`, a
  scoped `git archive` of commit `ef2cf6889824d5487db60dc1bdfdc6f9ce28a0df`,
  containing the relevant tracked Java sources, tests, access frontend and
  OpenAPI contract. This restored the source context needed for GREEN. The
  archive did not include POMs, Spring resources, `.env.example` or Compose;
  the configuration patch was generated locally from tracked HEAD files and
  checked independently. No loss of repository history or application data
  was demonstrated; the incident was a loss of access to source context.
- Cleanup: the GREEN script's Docker Go-template label lookup failed due to
  argument quoting under PowerShell. The script retained the synthetic
  PostgreSQL container rather than removing an unverified resource. Regression
  V2 verified the container label, image and ID before removing it.
- Integrity: the initial regression precheck rejected a reviewed file because
  the blob comparison did not account for CRLF/LF differences. Regression V2
  compared strict UTF-8 content normalized only from CRLF to LF, retained
  reverse-patch and changed-path checks, and independently checked the two
  configuration deltas. All checks and both regressions then passed.

For future handoffs, preserve the exact base commit, applied patches, checksums,
validation scripts and measured results. If remote source access fails again,
export a reviewed allowlist of tracked source, tests, POMs, relevant Spring
resources, migrations, Compose and `.env.example` from that commit. Inspect the
archive for secrets before sharing; exclude local `.env`, signing keys, logs,
database dumps, untracked files and repository history. Do not overwrite the
working tree or weaken integrity checks merely to resume a review.
