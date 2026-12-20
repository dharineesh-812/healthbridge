# Stage 4 insurance engine

HealthBridge checks fictional policies against simulated insurer contracts when a patient selects a verified doctor and hospital affiliation. A hospital-only check reports policy validity and network participation. The patient chooses one policy or self-pay when booking.

> Insurance results are simulated estimates for demonstration purposes and do not guarantee actual coverage or claim approval.

## Components

```mermaid
flowchart LR
  Patient --> Eligibility[Eligibility service]
  Eligibility --> Registry[Provider adapter registry]
  Registry --> CareShield[CareShield simulation]
  Registry --> MediSecure[MediSecure simulation]
  Registry --> HealthGuard[HealthGuard simulation]
  Eligibility --> Snapshot[(Eligibility snapshot)]
  Snapshot --> Booking[Booking revalidates policy and revisions]
```

```mermaid
classDiagram
    InsuranceApi --> EligibilityService
    InsuranceApi --> InsurancePolicies
    InsuranceApi --> InsurancePreauthorization
    EligibilityService --> InsuranceSnapshots
    EligibilityService --> InsuranceProviderRegistry
    InsuranceProviderRegistry o-- InsuranceProvider
    InsuranceProvider <|.. CareShieldInsuranceAdapter
    InsuranceProvider <|.. MediSecureInsuranceAdapter
    InsuranceProvider <|.. HealthGuardInsuranceAdapter
    CareShieldInsuranceAdapter --> SimulatedTransport
    MediSecureInsuranceAdapter --> SimulatedTransport
    HealthGuardInsuranceAdapter --> SimulatedTransport
    AppointmentService --> AppointmentInsurance
    AppointmentInsurance --> InsuranceSnapshots
```

Each Spring-managed adapter validates its synthetic member identifier pattern, maps its provider contract and interprets its result. The registry rejects duplicate registrations and discovers adapters through dependency injection. The catalog only offers active simulated adapters. A new adapter supplies a code, its contract and its coverage strategy. Administrator configuration associates that code with plans and coverage rules.

The transport uses Spring RestClient and an embedded HTTP simulator bound to a random IPv4 loopback port. Administrators configure only predefined fixture behavior. The adapter sends the scenario, service and simulated plan/network inputs. Member identifiers and policyholder information stay in HealthBridge.

| Provider | HTTP contract | Calculation strategy |
| --- | --- | --- |
| CareShield | `POST /careshield` accepts a demo fixture, network and benefit. Boolean eligibility and expiry, a confirmation and nested coverage data come back. | Applies the coverage percentage to the consultation fee. |
| MediSecure | `POST /medisecure` accepts a test case, facility and terms. Codes `00`, `41` and `14` represent valid, expired and invalid policies. | Subtracts the deductible, applies the coverage percentage, then subtracts co-payment from the resulting share. |
| HealthGuard | `POST /healthguard` accepts a nested member fixture and service. Nested eligibility contains the member status, service limits and reference. | Caps the service amount, applies the coverage percentage, then deducts the fixed deductible and co-payment on the eligible service amount. |

All strategies cap the insurer contribution against the fee, remaining benefit and maximum coverage, then round half-up to two decimals. The patient share is the fee minus the rounded insurer share. Unknown amounts are null. Confirmed exclusions can produce a zero contribution. Rules for an exact specialty take precedence over general rules, then exact consultation mode takes precedence over both-mode rules. Plan-specific network records take precedence over provider-wide records. Ties use the latest effective start date and stable identifier ordering. A matching rule's effective range uses the UTC date of verification.

## Verification and reuse

```mermaid
sequenceDiagram
    participant P as Patient portal
    participant E as Eligibility service
    participant D as PostgreSQL
    participant S as Simulated insurer
    participant A as Appointment service
    P->>E: Select affiliation and mode
    E->>D: Read verified context, fee, policies, rules and reusable snapshots
    D-->>E: Consistent read snapshot
    par Independent checks
      E->>S: Verify policy and benefits through adapter
      S-->>E: Provider-specific response
    and Independent checks
      E->>S: Verify another policy
      S-->>E: Provider-specific response
    end
    E->>D: Persist normalized results
    E-->>P: Comparison and optional recommendation
    P->>A: Idempotent booking with optional policy and check IDs
    A->>D: Lock slot and validate saved estimate
    A->>D: Commit appointment, notifications and insurance snapshot
    A-->>P: Appointment confirmation
```

Eligibility, network, policy verification and preauthorization are independent status fields. A valid policy and in-network hospital can still have a service exclusion. Hospital-only eligibility is preliminary and omits monetary estimates. An unavailable provider yields an unknown result while other policies continue independently. The recommendation considers current in-network comparable estimates with valid policies and required authorization satisfied. The patient always confirms the choice.

The default reusable period is 15 minutes and ends no later than UTC midnight. Failure results can be reused for up to 30 seconds. Reuse requires the patient and policy, matching service context and fee, the same policy and configuration revisions and the same active specialties. An associated snapshot belongs to a booking and is skipped for fresh booking comparisons. Refresh Eligibility bypasses ordinary cache reuse. Simultaneous requests for the same patient and context share in-flight work in this single backend process.

Eight worker threads and a bounded queue handle provider calls. A separate concurrent comparison limit protects the request path. The connection timeout defaults to 300 ms, the response timeout to 500 ms and the overall provider deadline to two seconds. The default permits two attempts with a 100 ms initial backoff for timeouts, temporary server errors and rate limiting. Validation and malformed responses fail immediately. The deadline bounds how long comparison waits for provider work. Read and write transactions surround the HTTP work.

| Setting | Default |
| --- | --- |
| `healthbridge.insurance.connect-timeout` | `PT0.3S` |
| `healthbridge.insurance.response-timeout` | `PT0.5S` |
| `healthbridge.insurance.attempts` | `2` |
| `healthbridge.insurance.retry-backoff` | `PT0.1S` |
| `healthbridge.insurance.overall-deadline` | `PT2S` |
| `healthbridge.insurance.validity` | `PT15M` |
| `healthbridge.insurance.preauthorization-poll` | `10000` milliseconds |

Spring environment overrides use uppercase names such as `HEALTHBRIDGE_INSURANCE_OVERALL_DEADLINE`.

## Preauthorization and booking

A patient can request simulated authorization from a current consultation estimate. The server serializes submissions per patient and deduplicates idempotency keys and active consultation contexts. The simulated rule resolves a request to approval, rejection or expiration. Approved authorizations can follow a refreshed estimate for the same unchanged, unbooked context. Approval expires after 30 days and must still apply on the selected appointment date. The booking UI keeps self-pay available while a request is pending.

The booking transaction retains its existing patient, doctor, provider and slot lock order. It validates both identifiers, patient ownership, affiliation, mode, fee, policy and configuration revisions, expiry and positive estimated coverage. When required, it verifies preauthorization as part of the database lookup. The selected identifiers participate in idempotency. Booking associates the snapshot atomically with the appointment and preserves the original estimate for history. The existing appointment insurance estimate stays applicable on reschedule only if it still satisfies the new appointment context. Otherwise the detail view marks it as historical. Cancellation preserves the historical estimate.

## Data protection and simulator limits

Policies use a masked display value and a domain-separated HMAC fingerprint for duplicate detection. The complete synthetic number is discarded after registration. The API does not provide retrieval or replacement of the full identifier. Set `HEALTHBRIDGE_INSURANCE_POLICY_KEY` to a stable base64 key of at least 32 random bytes for a persistent deployment. Local fallback uses the JWT secret. Changing either effective key changes duplicate-detection fingerprints, so keep the dedicated key stable and plan key rotation before deployment.

Declared validity dates remain self-reported. The adapter's status is shown separately. Patient APIs derive their identity from Spring Security and require the patient role. Administrator configuration and aggregated operational statistics require the administrator role. Historical details contain normalized statuses, names, masked identifiers and amounts. No live insurer connection, claims, payments or coordination of benefits are implemented.
