
# Research consent management

```mermaid
flowchart LR
  Invite[Synthetic participant invitation] --> Choose[Patient selects scope]
  Choose --> Active[Consent recorded under project lock]
  Active --> Release[Aggregate generation revalidates consent]
  Active --> Withdraw[Patient withdraws consent]
  Withdraw --> Invalidate[Invalidate affected releases within the same transaction]
  Invalidate --> Deny[Subsequent analytics and old export tickets denied]
```

Only the development fixture explicitly registers synthetic patients for eligibility. Eligible patients receive at most one invitation per approved proposal version. A pending request expires after 14 days by default or when the study ends. The recruitment limit defaults to 250. The researcher sees aggregate bands and cannot see the invited patient list or individual decisions.

```mermaid
sequenceDiagram
  participant R as Researcher
  participant S as Recruitment service
  participant DB as PostgreSQL
  participant P as Patient
  R->>S: Start recruitment
  S->>DB: Lock active approved version and evaluate typed criteria
  S->>DB: Insert unique invitations and audit
  S-->>P: In-app participation request
  P->>S: Read scope and submit affirmative grant or decline
  S->>DB: Verify patient, version, expiry and selected scopes
  S-->>P: Consent receipt and activity
```

Consent is limited to the reviewed purpose and version, selected categories, the study end date, and an optional export permission. Decline and withdrawal never affect medical records, appointments or coverage. A revised proposal needs a new invitation and decision. A later expiration pass records elapsed grants. Authorization checks enforce expiration immediately.

```mermaid
sequenceDiagram
  participant P as Patient
  participant C as Consent service
  participant D as PostgreSQL
  participant R as Researcher
  P->>C: Withdraw owned consent
  C->>D: Lock project, withdraw grant and invalidate affected versions
  C->>D: Append audit events in the same transaction
  C-->>R: Dataset invalidation notice
  C-->>P: Updated receipt
```

The patient’s history links application access and completed export events to consent through internal dataset membership. Previously downloaded files and responses already authorized for delivery can remain outside application control.
