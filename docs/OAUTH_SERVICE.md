# OAuth Service

The independent `oauth-service` Spring Boot application listens on port 8081 and owns identity accounts, BCrypt password hashes, account status, registered OAuth clients, grants, consent and the identity outbox in MySQL. Flyway creates its own schema. The public issuer is configurable and should match the HTTPS edge origin in production.

| Endpoint | Responsibility |
| --- | --- |
| `/actuator/health/readiness` | MySQL-backed readiness |
| `/.well-known/openid-configuration` | OIDC discovery |
| `/oauth2/authorize`, `/oauth2/token` | Authorization code and token issuance |
| `/oauth2/jwks` | Public RSA signing keys |
| `/api/v1/auth/register/{role}` | Self-registration |
| `/api/v1/auth/admin/users` | Administrator identity management |
| `/api/v1/auth/password` | Authenticated password change, session invalidation and identity version update |
| `/api/v1/auth/admin/operations` | Admin-only identity database, event backlog and authentication metrics |
| `/api/v1/auth/start`, `/refresh`, `/logout` under the auth prefix | Browser session |

Signing material is supplied as a protected PKCS12 file. The private key is never exposed through JWKS. See [security](OAUTH2_SECURITY.md) and [migration](DATABASE_MIGRATION.md).
