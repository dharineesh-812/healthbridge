# OAuth2 and OIDC security

```mermaid
sequenceDiagram
    Browser->>OAuth: Begin sign-in
    OAuth-->>Browser: Authorization redirect with state, nonce, S256 challenge
    Browser->>OAuth: Authenticate and authorize
    OAuth-->>Browser: Redirect with one-time code
    Browser->>OAuth: Callback to confidential browser client
    OAuth->>OAuth: Exchange code and PKCE verifier
    OAuth-->>Browser: Session cookie and dashboard redirect
    Browser->>OAuth: CSRF-protected token access
    OAuth-->>Browser: Short-lived access token
    Browser->>Core: Bearer access token
    Core->>Core: Validate RS256, issuer, audience, expiry, scope and identity projection
```

The database-backed authorization server issues five-minute access tokens and rotating seven-day refresh tokens. The confidential client keeps its refresh token in a server-side HTTP session. Access tokens remain in browser memory. Core retrieves public keys through JWKS and validates them locally. For medical, research and administrator operations the service also checks current token activity using time-bounded authenticated introspection. The application must be deployed with HTTPS and secure cookies. The development session store requires reauthentication after an OAuth process restart.

The account-security page requires the current password before accepting a replacement. OAuth hashes the new password, increments the identity version, revokes persisted OAuth grants, records an audit event and invalidates the current session. Core receives a versioned identity update through the RabbitMQ outbox. The browser renews short-lived tokens before expiration and retries pending identity projection reads for a bounded interval.
