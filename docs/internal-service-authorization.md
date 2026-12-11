# S03-11 — Internal service authorization

The old `TICKETYA_INTERNAL_KEY` has no runtime fallback. The header name remains
`X-TicketYa-Internal`; its value is now scoped to a directed service relationship.
`InternalLink` is the shared closed allowlist for incoming and outgoing method/path
checks. Public requests do not carry credentials; the outgoing interceptor removes
caller-provided internal headers and binds its own key to the configured exact HTTP(S)
origin. Automatic redirects are disabled; a redirect is not a successful business call.

| Direction | Method | Path |
|---|---|---|
| Evento → Cliente | POST | `/clientes/interno/notificaciones/publicacion` |
| Evento → Lugar | GET | `/lugares/interno/eventos/{id}/configuracion` |
| Evento → Lugar | POST | `/lugares/interno/eventos/precios-minimos` |
| Evento → Ticket | POST | `/ticket/interno/eventos/{id}/bloquear-ventas` |
| Evento → Ticket | POST | `/ticket/interno/eventos/{id}/procesar-cancelacion` |
| Evento → Ticket | POST | `/ticket/interno/eventos/{id}/notificar-cambio` |
| Ticket → Evento | GET | `/evento/interno/eventos/{id}` |
| Ticket → Cliente | POST | `/clientes/interno/notificaciones/compra` |
| Ticket → Cliente | POST | `/clientes/interno/notificaciones/cambio` |
| Ticket → Cliente | POST | `/clientes/interno/notificaciones/cancelacion` |
| Ticket → Lugar | GET | `/lugares/interno/sectores/{num}/precio` |
| Ticket → Lugar | GET | `/lugares/interno/reportes/eventos/{id}/sectores` |
| Ticket → Lugar | POST | `/lugares/interno/reservas/validar` |
| Ticket → Lugar | POST | `/lugares/interno/sectores/generales/reservas/validar` |
| Ticket → Lugar | POST | `/lugares/asiento/confirmar` |
| Ticket → Lugar | POST | `/lugares/interno/sectores/generales/confirmar` |
| Ticket → Lugar | POST | `/lugares/interno/asientos/{num}/liberar-venta` |
| Ticket → Lugar | POST | `/lugares/interno/sectores/generales/{num}/liberar-venta` |
| Ticket → Lugar | DELETE | `/lugares/reservas/{num}` |
| Ticket → Lugar | DELETE | `/lugares/sectores/generales/reservas/{num}` |

The two DELETE reservation routes retain JWT authorization and the original
controller ownership/administrator checks. The internal branch is limited to
Ticket → Lugar and the cancellation method/path. Private wildcard routes deny
unlisted operations, even with a valid JWT. The Gateway continues stripping the
external internal header. The allowlist uses raw paths with simple numeric IDs or
ASCII alphanumeric/underscore/hyphen event IDs (generated UUIDs and demo IDs).
Percent-encoded or ambiguous path segments do not receive internal authorization.
Validate imported event identifiers before cutover if legacy data is present.

## Configuration and deployment

Generate six independent random 256-bit keys locally (64 hexadecimal characters).
Do not reuse credentials or include them in Git, logs, chat, or command arguments.
Compose requires the new variables and passes only the relevant ones to each
business service. Empty or missing values outside Compose disable the corresponding
link; duplicate configured credentials within a service fail startup.
The coordinated cutover must additionally verify all six values are distinct globally.
The existing base URL settings must identify the same direct service origins used by
callers, not Gateway or a proxy with redirects. Do not start a mixed old/new stack.
No schema changes are needed. Keep a protected configuration/image rollback plan
and validate all four service images before coordinated activation. Retire the old
shared secret after cutover. Do not automatically rotate .env from this code patch.

This reduces lateral privilege but is not cryptographic service identity or transport
security: the receiver also knows its incoming secret, and HTTP remains unencrypted.
Network segmentation and transport security are separate follow-up work (S03-20).

## Validation

The initial RED reproduced six expected failures and four passing controls.
GREEN retains the assertions, changes only the obsolete factory setup, and adds
shared policy, outgoing HTTP and real security-filter tests for all 20 operations.
An isolated loopback redirect test verifies no forwarding. Existing fixtures are
rebound to directional configuration; prior business/JWT assertions remain.

Ordinary regression: 1,080/1,080 passed across seven modules in two executions
on the same GREEN. The initial Lugar multi-instance connection error and nine
skipped concurrency cases were resolved by running only those ten tests with
an isolated PostgreSQL instance. Its automatic removal was confirmed separately.
Integration regression: 154/154 across 24 suites, using four isolated PostgreSQL
instances, MongoDB and Redis. Combined result: 1,234/1,234 distinct tests,
including 73 new ordinary cases, with no remaining failures, errors or skips.
All six integration containers were removed; prior containers were preserved.

Synthetic HTTP smoke: four new application images built; six directed links
exercised through four representative business flows (event search with price,
Ticket report, publication notification and event-change notification). The first
smoke stopped at a price assertion. A revised readiness and JSON extraction
procedure verified the same minimum price in PostgreSQL, the internal Lugar
endpoint and Evento search. All four flows and 18/18 negative HTTP checks
(missing, legacy and cross-link credentials) passed. Both synthetic projects
were removed; existing containers and synthetic build images were preserved.
This smoke exercises all six links, not every private operation individually.

## Local coordinated cutover

Read-only compatibility queries found zero incompatible identifiers in 23 rows
across seven tables in Evento, Lugar and Ticket. Six independent keys were
prepared privately and all 12 assignments validated; Gateway receives none.
Four known stopped rehearsal containers sharing Compose labels were explicitly
preserved after correcting the initial preflight selection check.

Four previous application images were tagged for recovery; four new images were
built and activated together using the validated candidate configuration. All 12
credential assignments were confirmed against the new containers. The old global
key is absent from active Compose configuration. Operational Gateway checks
passed: event search with positive price, administrator login HTTP 200, Ticket
report HTTP 200 and rejection of an internal route with administrator JWT.
All twelve involved services were stopped or not started at completion; the four
historical containers were preserved. No volumes were removed. No data migration
was performed by this change; normal startup tasks were not disabled.

Private configuration, real credentials and recovery backups remain outside Git.
Keep the backups and previous images protected for the agreed rollback window.
A rollback would require a coordinated old-image and old-configuration restore,
not a mixed old/new stack. Other installations require separate provisioning and
compatibility checks. Directional shared secrets do not provide mutual TLS or
transport encryption; S03-20 remains separate. No new frontend regression is claimed.
