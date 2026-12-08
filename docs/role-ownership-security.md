# Role-based access and resource ownership (S03-07)

## Finding and evidence

The 12 operations below checked a request's customer identifier or the stored
Ticket/Compra owner against the authenticated subject, without also requiring
the CLIENTE role. ADMINISTRADOR already had explicit permission. In Lugar,
the missing role check permitted authenticated ORGANIZADOR and PERSONAL_ACCESO
users to request stock using their own subject as the customer identifier.
For existing customer data in Cliente and Ticket, access as a different role
requires the subject to match the relevant customer or stored owner. The
tests use a deliberately shared synthetic subject; no collision in actual
account data is asserted.

The RED tests ran on main's merge commit dde8cf0 (PR #30) with only the three
test classes added. Real MVC, production method authorization and ephemeral
RS256 JWT validation were exercised, using business service/repository doubles.
Ticket used the actual PermisosTicketService with repository doubles.

| Module | Cases | Expected/observed failures |
| --- | ---: | ---: |
| cliente-service | 65 | 10/10 |
| lugar-service | 52 | 8/8 |
| ticket-service | 39 | 12/12 |
| Total | 156 | 30/30 |

24 failures were unexpected HTTP successes (200 or 201) for forbidden roles;
another six were unwanted repository interactions for forbidden roles that
received HTTP 403. The other 126 tests passed, with no errors or skips.
This demonstrates authorization behavior, not committed application data
modifications or an actual account collision.

Classification: primarily OWASP API5:2023 (Broken Function Level
Authorization), with object ownership controls relevant to API1:2023.
Role permission and object ownership are distinct requirements.

## Correction and permission matrix

All user-facing operations listed here require ADMINISTRADOR or a CLIENTE
whose identity meets the operation-specific ownership condition. Other user
roles receive 403 on otherwise valid requests, even with a matching subject.
Missing or invalid JWTs receive 401, except for the existing direct
service-to-service cancellation path described below.

| Method and route | CLIENTE condition | Administrative rule |
| --- | --- | --- |
| GET /clientes/{id} | JWT subject equals id | Allowed |
| PATCH /clientes/{id}/email | JWT subject equals id | Allowed |
| POST /clientes/preferencias | JWT subject equals idCliente; existing persisted owner remains immutable | Allowed; persisted owner remains immutable |
| GET /clientes/{id}/recomendaciones | JWT subject equals id | Allowed |
| GET /clientes/{id}/notificaciones | JWT subject equals id | Allowed |
| POST /lugares/reservar | JWT subject equals idCliente | Allowed |
| POST /lugares/sectores/generales/reservar | JWT subject equals idCliente | Allowed |
| DELETE /lugares/reservas/{idAsiento} | JWT subject equals idCliente; persisted reservation belongs to idCliente | Allowed; persisted owner check still applies |
| DELETE /lugares/sectores/generales/reservas/{idReserva} | JWT subject equals idCliente; persisted reservation belongs to idCliente | Allowed; persisted owner check still applies |
| GET /ticket/{id} | PermisosTicketService checks stored ownership | Allowed |
| GET /ticket/compras/{idCompra} | PermisosTicketService checks stored ownership | Allowed |
| POST /ticket/compras/{idCompra}/reintentar | PermisosTicketService checks stored ownership | Allowed |

The checks are in destination controllers. The CLIENTE role is evaluated
before the Ticket ownership lookup, so a forbidden role cannot trigger it.
Business validation and existing status codes for authorized requests
remain unchanged. The atomic MongoDB preference ownership check is unchanged.

Lugar's two DELETE routes retain the existing alternative authorization
based on the valid internal credential for direct service-to-service requests.
This does not bypass the persisted reservation-owner check in the service;
a supplied owner different from the stored owner is an HTTP 409 conflict,
including for ADMINISTRADOR and internal callers. A wrong internal credential
does not authorize requests. No new internal authentication mechanism or
Gateway exposure is introduced.

OpenAPI public role lists remain unchanged; the descriptions now clarify
both requirements. No frontend change, database migration, JWT format,
service interface or dependency update is needed.

## Verification plan

- Retain the original 156 MVC cases unchanged. Assert correct HTTP status,
  authorized service calls, no business service calls after denial and no
  ownership lookup for forbidden Ticket roles. Cover all four roles,
  owner/non-owner, missing tokens, wrong signatures, expired tokens and
  synthetic internal credentials.
- Add two real MongoDB cases to PreferenciasAuthorizationIT. Each verifies
  both a rejected insert and a rejected update under a wrong role sharing
  the original customer's synthetic subject, and checks the original
  document and document count. Existing atomic owner tests remain.
- Add ten ReservaRolOwnershipPersistenceIT cases using real PostgreSQL,
  Flyway, Hibernate validate, actual MVC and production services. Check
  persisted seats, reservations, stock counters and related sale/release
  rows after rejected creation or cancellation; verify valid reservations
  and cancellations and preserve the persisted owner guard for CLIENTE,
  ADMINISTRADOR and the internal caller.
- Use only the dedicated synthetic database ticketya_security_reserva_rol_test
  on the isolated schema-test PostgreSQL (default port 5439; override
  ticketya.lugar-security-test.port for a dedicated local instance). The
  fixture uses uniquely named rows and removes only its own fixtures.
- Run complete ordinary and integration suites separately. Directed runs
  must not be added to their totals. Verify Compose configuration and diff.

## Verification evidence (S03-07)

Validation completed on Windows against base commit dde8cf0 with the
S03-07 working-tree changes applied, using synthetic data and isolated
infrastructure. All original RED cases passed unchanged after GREEN.

| Verification | Result |
| --- | --- |
| Original RED | 156 cases: 30 expected failures, 126 passes; no errors or skips |
| Directed GREEN | 156/156 passed |
| Ordinary backend regression | 923/923 passed |
| Integration regression | 116/116 passed |
| Non-overlapping backend total | 1,039/1,039 passed; no failures, errors or skips |
| Real MongoDB preference authorization suite | 9/9 passed (2 new cases) |
| Real PostgreSQL reservation authorization suite | 10/10 passed (10 new cases) |
| Docker Compose configuration | Passed (exit code 0) |
| Git diff check | Passed |

The module results were:

| Module | Ordinary | Integration |
| --- | ---: | ---: |
| http-common | 14 | 0 |
| security-common | 6 | 0 |
| cliente-service | 180 | 44 |
| evento-service | 163 | 11 |
| lugar-service | 207 | 32 |
| ticket-service | 296 | 29 |
| api-gateway | 57 | 0 |
| Total | 923 | 116 |

The directed and persistence suites are already included in these totals.
Compared with the S03-06 baseline (767 ordinary and 104 integration cases),
S03-07 adds 156 ordinary and 12 integration tests, for 168 new individual
cases. The regression verified unique test identities across both runs.

The integration cases exercised real MongoDB documents and PostgreSQL
rows through the Spring MVC test boundary. They demonstrated that forbidden
requests leave the original preferences, reservations and stock unchanged,
while authorized reservation and cancellation paths remain functional.
The Ticket authorization cases verified that disallowed roles perform no
ownership lookup or business service call. No real account collision,
production data access or deployed HTTP end-to-end rehearsal is claimed.

The regression used four disposable PostgreSQL instances and 17 synthetic
application/test databases, plus isolated MongoDB and Redis. All temporary
containers were removed and all five previous test containers were
restarted. No prior test databases or main application data were removed.
The main stack was not redeployed; Compose validation was configuration-only.
No frontend files changed; the previous Angular baseline remains 68/68.
No migration or dependency changes were required.

## Residual boundaries

The shared internal credential, stock-abuse protection for legitimate
customers, identity provisioning and other security findings remain separate
scope. This change is not a complete authorization audit or OWASP certification.

References:
- OWASP API5:2023: https://owasp.org/API-Security/editions/2023/en/0xa5-broken-function-level-authorization/
- OWASP API1:2023: https://owasp.org/API-Security/editions/2023/en/0xa1-broken-object-level-authorization/
