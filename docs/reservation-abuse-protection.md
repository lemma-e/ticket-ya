# Reservation abuse protection (S03-08)

## Finding

An authenticated customer could hold more inventory than the existing purchase limit by
repeating reservation requests, switching sectors or combining numbered seats and general
admission. Inventory row locks prevented double booking of an individual resource but did
not serialize requests for the same customer/event across different resources.
The RED integration suite reproduced 11 assertion failures out of 17 cases, including
all three concurrent combinations. Excess requests succeeded and modified inventory.
Classification: OWASP API6:2023 (Unrestricted Access to Sensitive Business Flows).

## Policy

- Default: at most **four active entries held per customer and event**, across all
  sectors and both reservation types. Each numbered seat counts as one; general
  reservations count their quantity.
- A hold is active if it is in RESERVADO / RESERVADA state and its expiration is in
  the future. Expired, cancelled and confirmed reservations do not consume the quota,
  even when the background expiry job has not run yet.
- The event comes from the persisted seat/sector association, not from the request.
  Existing unconfigured sectors may still be created and listed, but cannot accept
  new holds until assigned to an event. Existing cancellation and expiry paths remain
  unchanged. The administrative reservation path uses the recipient's same quota.
- Exceeding the budget returns HTTP 409. Failure to resolve or check the budget due
  to a quota infrastructure error rejects the request with HTTP 503 and a generic
  message. Successful requests keep the existing 200 / 201 contracts and ten-minute TTL.

## Atomic admission

Both reservation entrypoints call the same ReservaCuotaService within the existing
inventory transaction (MANDATORY propagation). The service verifies the quantity and
takes a PostgreSQL transaction-level advisory lock on a namespaced, length-prefixed
customer/event key. The 64-bit hash is a lock identifier, not a security credential.
Hash collisions can cause extra waiting, but cannot merge quotas: the count uses the
exact persisted customer and event identifiers.

The count runs in a separate SQL statement **after** the lock is acquired. Both
active quantities are read in one database snapshot. READ COMMITTED is required; an
incompatible isolation level fails closed. The next transaction therefore observes
the previous commit before admission. The advisory lock is released by commit or
rollback. Acquiring it before inventory row locks keeps a common acquisition order.
The existing seat/sector pessimistic locks and stock checks are preserved, followed
by the existing write. No reservation is written before admission. The event
association is checked again after the inventory row is locked.

Cancellation, sale confirmation and expiry can only reduce the active hold count;
they retain their existing inventory locks and do not need to acquire quota locks.
A simultaneous reduction can conservatively cause a rejection until retried.

References:
- PostgreSQL 16 transaction isolation: https://www.postgresql.org/docs/16/transaction-iso.html
- PostgreSQL 16 advisory locks: https://www.postgresql.org/docs/16/explicit-locking.html
- OWASP API6:2023: https://owasp.org/API-Security/editions/2023/en/0xa6-unrestricted-access-to-sensitive-business-flows/

## Configuration and rollout

`TICKETYA_RESERVAS_MAX_ENTRADAS` (default 4), or Spring property
`ticketya.reservas.max-entradas`. Values must be positive integers; use the same
configuration on all Lugar instances sharing a database. Do not mix versions of
the admission policy during a rollout: all reservation writers must use the lock.
Stop admission or coordinate replacement of all Lugar instances before reopening
reservation traffic. No migration, data rewrite, schema reset or new dependency
is required. Existing holds over the cap are not revoked; further holds are rejected
until the active amount allows them. Existing cancellations and normal expiration
remain available.

The existing Ticket purchase limit remains independent and unchanged. The quota
does not include completed purchases; Ticket still validates the purchase cap.
No Redis dependency or gateway-only enforcement is introduced.

## Verification scope

- Real PostgreSQL with synthetic fixtures: individual and accumulated requests,
  cross-sector/mixed inventory, four-entry boundary, admin recipient scope, no
  side effects, separate customers/events, cancellation/expiry/confirmation,
  unassigned event data, concurrent requests, rollback/retry.
- Independent application contexts sharing the same synthetic database: wait for
  an actual advisory lock in pg_locks, commit the first hold, reject the second.
- Separate configuration exercise with a two-entry cap.
- MVC error mapping and existing service/authorization regressions.

## Residual risks

This is one per-account per-event business-flow control, not a general bot or
distributed denial-of-service defense. Multiple accounts can still accumulate
holds. There is no global account creation limit or general request throttle here.
PostgreSQL is authoritative; application and database clocks should be synchronized.
Measure admission query plans and lock contention with representative volume before
a public deployment; indexing and admission rate controls remain separate work.
No OWASP compliance or certification is claimed.
