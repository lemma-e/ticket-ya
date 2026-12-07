# Purchase transaction and reservation consistency

## B02-16 — Seat reservations

PostgreSQL alone decides whether a numbered seat is available, reserved, expired
or sold. The existing row locks, owner/event/sector checks, ten-minute expiry and
idempotent confirmation are preserved. Lugar no longer needs Redis at runtime.
Redis remains necessary for other services (event cache and waiting queue).
Old reservation keys expire naturally; do not flush the shared Redis database.

## B02-20 — Single issuance flow

Both POST /ticket/comprar and its historical alias POST /ticket/emitir use CompraService.
POST /ticket/comprar-general is unchanged. The obsolete unmapped controller method
and standalone TicketService emission method are removed, along with tests specific
to that removed behavior. Canonical purchase, validation, precision, QR and refund
tests remain. No historical tickets are modified.

## B02-21 — Transaction boundaries

1. Under event and customer/event PostgreSQL advisory locks, validate the request,
   idempotency, capacity, price, queue and reservations, process the simulated
   payment, and persist a PENDIENTE_CONFIRMACION purchase and its tickets.
2. Only after transaction 1 successfully commits, acquire both locks again,
   reload the purchase, check the cancellation barrier and send the durable
   ticket identifiers to Lugar. A successful remote confirmation updates the
   purchase to CONFIRMADA; an uncertain response leaves it pending. Retrying an
   already confirmed purchase does not charge or confirm remotely again.
3. After transaction 2 commits, the normal purchase/retry use case attempts to
   advance the waiting queue. Queue failure is logged and cannot undo the sale.

If the first commit fails, no remote sale confirmation is sent. If the second
commit fails, the pending purchase and original ticket IDs and QR codes survive.
The existing idempotent recovery operation can retry with those IDs.
If cancellation establishes the barrier between commits, normal confirmation
does not start, and pending recovery is reserved for the cancellation process.
Existing HTTP status and JSON contracts are preserved.

This is not a distributed ACID transaction or a real payment integration.
A crash after a simulated payment but before the initial commit cannot be recovered
from a nonexistent local purchase; a real provider needs its own durable payment
idempotency and reconciliation. A pending sale can still require manual recovery
if the remote reservation expires or has an irreconcilable conflict. Queue
release remains best effort and can be retried by a confirmed client replay,
as before. Neither the queue operation nor remote confirmation is exactly-once.

## Tests

Use isolated test databases exclusively. CompraCommitIT requires a disposable
PostgreSQL instance on localhost:5438, database ticketya_ticket_consistency_test,
username postgres and test-only password ticketya-consistency-test. It uses
create-drop and creates temporary triggers to force actual commit failures.
It does not require a running Lugar service or Redis: remote calls are simulated
and PostgreSQL state is verified from a second physical connection.

    mvn -f backend/pom.xml -pl ticket-service -am -Dtest=CompraCommitIT -Dsurefire.failIfNoSpecifiedTests=false test
    mvn -f backend/pom.xml -pl ticket-service -am clean test

Lugar regression tests include ReservaPostgresTest and the existing concurrency
suite with a disposable PostgreSQL database and failing Redis mocks. See the
existing integration-test instructions before running database tests.
