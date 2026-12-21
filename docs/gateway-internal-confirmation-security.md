# S03-12 — Gateway isolation of internal seat confirmation

## Scope and threat model

The API specification of the internal seat-confirmation operation is
`POST /lugares/asiento/confirmar`. This route does not use the
`/lugares/interno/**` prefix. Before S03-12, an authenticated request could pass
the Gateway authorization policy and be forwarded to Lugar regardless of its
JWT role. The Gateway integration tests reproduced forwarding to a simulated
destination, which returned HTTP 200. This does not demonstrate an unauthorized
sale against the real Lugar service: S03-11 already restricts confirmation at
the destination to the authorized internal service relationship.

## Policy and compatibility

- Gateway explicitly denies the exact confirmation path and its descendants
  (`/lugares/asiento/confirmar/**`) before general authentication or routing.
- A valid external JWT is not sufficient for internal confirmation, including
  customer, organizer and administrator identities. A spoofed internal header
  cannot change this rule. Anonymous requests remain unauthorized.
- The existing internal-route deny rules and header sanitization remain intact.
- Ticket continues to call Lugar directly using the scoped Ticket-to-Lugar
  relationship introduced in S03-11. No destination policy, internal credential,
  service URL, database schema, dependency or frontend change is made here.
- The legitimate customer reservation route and public Lugar queries retain
  their existing Gateway routing behavior.

## Verification

Baseline: `cd8e78680045b3eb55afb327cf9bea3ad1c18266` (S03-11 closed).

`GatewayRoutingTest` adds eight cases against the actual Gateway application
with synthetic downstream HTTP servers. A unique trace identifier is recorded
by the downstream stub to verify forwarding (or its absence).

| Scenario | Expected result |
| --- | --- |
| Confirmation with a valid customer, organizer or administrator JWT | 403; no downstream request (three cases) |
| Confirmation with a valid administrator JWT and spoofed internal header | 403; no downstream request |
| Confirmation without JWT, with and without a spoofed internal header | 401; no downstream request (two cases) |
| Authenticated reservation | 200 from the routing stub; downstream request observed |
| Public Lugar query | 200 from the routing stub; downstream request observed |

RED: 31 tests, 27 passed, 4 expected failures, 0 errors, 0 skipped.
All four failures reported actual HTTP 200 instead of 403 and observed
forwarding to the stub. GREEN: 31/31, 0 failures, 0 errors, 0 skipped.

Backend ordinary-test regression on 2026-12-21:

| Module | Reported | Passed | Initially skipped |
| --- | ---: | ---: | ---: |
| api-gateway | 65 | 65 | 0 |
| cliente-service | 241 | 241 | 0 |
| evento-service | 164 | 164 | 0 |
| http-common | 41 | 41 | 0 |
| lugar-service | 226 | 217 | 9 |
| security-common | 27 | 27 | 0 |
| ticket-service | 324 | 324 | 0 |
| **Total** | **1088** | **1079** | **9** |

The clean reactor reported BUILD SUCCESS, with zero failures or errors.
The nine initially skipped LugarConcurrencyTest cases were then enabled and
executed against the disposable isolated PostgreSQL test database: 9/9 passed,
with no failures, errors or skips. Thus all 1088 distinct reported ordinary
cases passed across the two successful executions (not one all-enabled run).

The first reactor attempt could not connect to the isolated test PostgreSQL;
the initial enabled concurrency attempt inherited incompatible datasource
credentials. Both environment issues were resolved using the isolated database
and temporary test-only datasource settings, without changing application code
or production credentials.

## Operational boundaries

The test evidence concerns the Gateway application and synthetic downstream
routing, plus the ordinary backend regression. The 31 targeted Gateway cases
are included in the 65 Gateway regression cases, not counted again.
Separate infrastructure-dependent integration suites and the coordinated
deployed environment were not rerun as part of this intervention. The
destination authorization from S03-11 remains necessary; the Gateway denial
does not replace it. No deployed-image activation is claimed.

Refs #2.
