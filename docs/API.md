# HealthBridge API

## Available

| Method and path | Result |
| --- | --- |
| `GET /api/v1/health` | Overall Spring Boot and PostgreSQL health. Normal results are HTTP 200 with `{"status":"UP"}` and HTTP 503 with `{"status":"DOWN"}`. |

Operational monitoring can call `/api/v1/health`. Vite forwards API requests to Spring Boot during local development.

## Two-service identity endpoints

The same-origin edge routes these paths to OAuth Service. Healthcare profile endpoints remain in Core. The public OpenID discovery document is available at `/.well-known/openid-configuration`, with public verification keys at `/oauth2/jwks`.

| Access | Method and path |
| --- | --- |
| Public | `GET /api/v1/auth/csrf`, `POST /api/v1/auth/register/{patient,doctor,researcher}`, `GET /api/v1/auth/start` |
| OAuth browser flow | `GET /oauth/sign-in`, `/oauth2/authorize`, `/login/oauth2/code/healthbridge` |
| Session | `POST /api/v1/auth/refresh`, `POST /api/v1/auth/logout`, `GET /api/v1/auth/identity` |
| Signed-in account | `POST /api/v1/auth/password`, Core `GET /api/v1/auth/me` and role-specific profile endpoints |
| Administrator | `GET /api/v1/auth/admin/users`, `PATCH /api/v1/auth/admin/users/{id}/status`, `GET /api/v1/auth/admin/operations` |

The authorization code exchange uses S256 PKCE. The OAuth service keeps rotating refresh grants server-side and the browser keeps its short-lived access token in memory. Protected Core requests use the bearer token and write requests include the CSRF token. See [OAuth security](OAUTH2_SECURITY.md).

## Legacy rollback identity endpoints

| Access | Method and path |
| --- | --- |
| Public session | `GET /auth/csrf`, `POST /auth/register/{patient,doctor,researcher}`, `POST /auth/login`, `POST /auth/refresh`, `POST /auth/logout` |
| Signed-in account | `GET /auth/me`, `GET` and `PUT /{patients,doctors,researchers}/me` for the matching role |
| Administrator | `GET /admin/users`, `GET /admin/verifications`, `PATCH /admin/users/{id}/status`, `PATCH /admin/{doctors,researchers}/{id}/verification` |

Paths in the identity, discovery, and appointment tables use the `/api/v1` prefix. Sign-in and refresh return an access JWT and set a scoped HttpOnly refresh cookie. Send `Authorization: Bearer <accessToken>` on protected requests. For write requests, retain the CSRF cookie returned by `GET /auth/csrf` and send the token as `X-XSRF-TOKEN`.

## Discovery endpoints

Paths below use the `/api/v1` prefix. Identity and role prerequisites are listed in the [architecture plan](ARCHITECTURE.md#stage-2-implementation-plan).

| Area | Endpoints |
| --- | --- |
| Doctor discovery | `GET /doctors`, `GET /doctors/{doctorId}`, `GET /doctors/{doctorId}/affiliations`, `GET /doctors/{doctorId}/schedules` |
| Hospital discovery | `GET /hospitals`, `GET /hospitals/{hospitalId}`, `GET /hospitals/{hospitalId}/doctors` |
| Specializations and matching | `GET /specializations`, `POST /discovery/match` |
| Doctor management | `PUT /doctors/me/professional-profile`, `GET` and `POST /doctors/me/affiliations`, `POST /doctors/me/schedules`, `PUT` and `DELETE /doctors/me/schedules/{scheduleId}`, `POST /doctors/me/schedule-exceptions` |
| Hospital administration | `GET /admin/discovery/hospitals`, `POST /admin/hospitals`, `PUT /admin/hospitals/{hospitalId}`, `PATCH /admin/hospitals/{hospitalId}/status`, `PATCH /admin/hospitals/{hospitalId}/verification` |
| Catalog and affiliation administration | `GET /admin/discovery/{specializations,affiliations}`, `POST /admin/specializations`, `PUT /admin/specializations/{specializationId}`, `PATCH /admin/affiliations/{affiliationId}/verification` |

Doctor search combines name, specialty, hospital, city, fee range, minimum experience, mode, language, and consultation day. Hospital search combines name, city, and specialization. The doctor's discovery workspace is `GET /doctors/me/discovery`. Doctors update affiliations with `PUT /doctors/me/affiliations/{id}`. An omitted or null `scheduleId` in `POST /doctors/me/schedule-exceptions` creates doctor-wide leave. A supplied `scheduleId` creates a schedule exception. Both use inclusive `fromDate` and `toDate`.

## Appointment endpoints

| Access | Method and path | Parameters and result |
| --- | --- | --- |
| Public | `GET /affiliations/{id}/slot-dates` | Hospital time zone and dates with published available or occupied slots. |
| Public | `GET /affiliations/{id}/slots`, `GET /slots/{id}` | Supply a hospital-local `date` for the affiliation endpoint. Returns provider details, fee, modes and slots. Individual slot lookup returns its public status. |
| Patient | `POST /appointments` | `Idempotency-Key`, `slotId`, `mode` and optional `reason`. Returns HTTP 201 and the original confirmation on an identical replay. |
| Patient | `GET /appointments/me`, `GET /appointments/{id}` | Own appointments. List accepts `group=UPCOMING`, `COMPLETED`, or `CANCELLED`. |
| Patient | `POST /appointments/{id}/cancel`, `POST /appointments/{id}/reschedule` | Supply `reason` for cancellation or replacement `slotId` for rescheduling. Returns the updated appointment. |
| Doctor | `GET /doctors/me/appointments`, `GET /doctors/me/appointments/{id}` | Assigned appointments. Filter by hospital, hospital-local date, or group. |
| Doctor | `POST /doctors/me/appointments/{id}/{check-in,complete,no-show,cancel}` | Performs the named transition. Cancellation requires a `reason`. |
| Patient | `POST /slots/{id}/waitlist`, `GET /waitlist/me`, `DELETE /waitlist/{id}` | Join an eligible occupied slot, list your entries or withdraw. |
| Offered patient | `POST /waitlist/{id}/accept` | `Idempotency-Key`, `mode` and optional `reason`. Returns HTTP 201 and creates an appointment only during a valid offer. |
| Signed-in user | `GET /notifications`, `GET /notifications/unread-count`, `PATCH /notifications/{id}/read` | List, count unread or mark an owned notification read. |
| Administrator | `GET /admin/appointments`, `GET /admin/appointments/{id}`, `POST /admin/appointments/{id}/cancel` | Returns global status counts and filtered page, reads an appointment, or cancels with a `reason`. |
| Administrator | `POST /admin/appointment-slots/generate` | Runs slot generation now and returns the number of newly activated slots. |

Appointment list responses include `items`, `page`, `size`, and `hasNext`. Pages are zero-based and sizes range from 1 to 100. Booking, rescheduling, expired offers, and invalid transitions return HTTP 409 when the current state prevents the request. Resend the same booking payload and key after a lost response. A changed payload with the same key returns HTTP 409. See [the appointment engine](APPOINTMENT_ENGINE.md) for the lifecycle and configuration.

Swagger UI is at `/swagger-ui/index.html`. OpenAPI JSON is at `/v3/api-docs`.

## Stage 4 simulated insurance

All paths below use the `/api/v1` prefix. Patient endpoints use the authenticated patient identity. Catalog responses include supported capabilities and identify simulated integrations. Write requests use the existing CSRF token flow.

| Access | Method and path | Inputs and results |
| --- | --- | --- |
| Patient | `GET /insurance/providers`, `GET /insurance/providers/{id}/plans` | Active registered simulation adapters and their active plans. |
| Patient | `POST /insurance/policies` | Provider and plan IDs, synthetic policy number, policyholder name, relationship, declared date range and optional primary selection. Returns HTTP 201 with a masked identifier. |
| Patient | `GET /insurance/policies/me`, `GET /insurance/policies/{id}` | Owned policies and their latest reusable provider verification status. |
| Patient | `PUT /insurance/policies/{id}` | Change policyholder name, relationship and declared validity dates. |
| Patient | `PATCH /insurance/policies/{id}/primary`, `PATCH /insurance/policies/{id}/deactivate` | Change the primary policy or deactivate an owned policy. |
| Patient | `POST /insurance/eligibility/check` | Send `affiliationId` and `mode` for a consultation or `hospitalId` for a preliminary hospital check. Optional `refresh` bypasses reuse. Returns `results`, `recommendedCheckId`, `noPolicy` and `simulated`. |
| Patient | `GET /insurance/eligibility/me`, `GET /insurance/eligibility/{id}` | Paginated history and a specific owned result with four independent status dimensions. The optional `search` parameter on `/me` matches doctor, hospital, insurer and plan names across the patient's history before pagination. |
| Patient | `POST /insurance/preauthorizations` | Send `eligibilityCheckId` and an `Idempotency-Key`. Returns HTTP 201 with a simulated request status and reference. |
| Patient | `GET /insurance/preauthorizations/me`, `GET /insurance/preauthorizations/{id}` | Paginated requests and an owned request's current status. |
| Patient | `POST /appointments` | Existing booking body plus optional `policyId` and `eligibilityCheckId`. Omit both for self-pay. Returns HTTP 409 for stale or incompatible estimates. |
| Patient | `GET /appointments/{id}/insurance` | Owned appointment payment preference and historical estimate. Self-pay returns the fee and no insurer or contribution amounts. |
| Administrator | `GET /admin/insurance/{providers,plans,networks,coverage-rules}` | Paginated configuration. |
| Administrator | `POST /admin/insurance/{providers,plans,networks,coverage-rules}`, `PUT /admin/insurance/{providers,plans,networks,coverage-rules}/{id}` | Create or update simulated configuration. |
| Administrator | `PATCH /admin/insurance/providers/{id}/status` | Send `active` to activate or deactivate a simulated provider. |
| Administrator | `GET /admin/insurance/statistics` | Aggregate checks, successful responses and failures by provider, latest outcomes, failure counts and pending simulated preauthorizations. |

Insurance lists use zero-based `page` and `size` from 1 through 100. Server-side ownership returns HTTP 404 for other patients' resources. Concurrent or duplicate changes return a standardized conflict response. Provider failures return an individual unknown result with a recoverable failure code. Null contributions represent unknown estimates or hospital-only checks. See the [insurance engine](INSURANCE_ENGINE.md).

## Stage 5 medical records

These paths use the `/api/v1` prefix and the existing JWT and CSRF conventions. Clinical data is restricted to patients, verified authors and currently authorized recipients. Administrators use the separate operational endpoints. List responses use bounded `page` and `size` parameters.

| Area | Methods and paths | Behavior |
| --- | --- | --- |
| Records | `POST /medical-records`, `GET /medical-records/me`, `GET /medical-records/{id}`, `PUT /medical-records/{id}`, `PATCH /medical-records/{id}/archive`, `GET /medical-records/{id}/versions` | Patient metadata and filtered lists, authorized details and versions. Create accepts optional `supplementTo`. Updates and archival require `expectedVersion` and `changeReason`. |
| Catalog and summary | `GET /medical-records/categories`, `GET /medical-records/upload-limits`, `GET /medical-records/summary` | Current document categories, configured limits and patient counts. |
| Documents | `POST /medical-records/{id}/documents`, `GET /medical-records/{id}/documents`, `GET /medical-records/{id}/documents/{document}/download` | Multipart field `file`. Results report processing state, scan outcome and checksum when available. Downloads are authenticated streamed attachments. |
| Clinician workspace | `GET /doctors/me/appointments/{id}/medical-records`, `GET /doctors/me/shared-medical-records` | Assigned appointment summary, authored notes and approved shared records. |
| Notes | `GET` and `POST /doctors/me/appointments/{id}/consultation-notes`, `GET` and `PUT /consultation-notes/{id}`, `POST /consultation-notes/{id}/finalize` | Doctor-entered notes and explicit publication for completed appointments. |
| Prescriptions | `POST /doctors/me/appointments/{id}/prescriptions`, `GET` and `PUT /prescriptions/{id}`, `POST /prescriptions/{id}/issue`, `GET /prescriptions/me` | Structured clinician-entered items and read-only issued records for the patient. |
| Requests | `POST /medical-records/{id}/access-requests`, `GET /medical-records/access-requests/me`, `POST /medical-records/access-requests/{id}/{approve,reject}` | Appointment-backed request, patient inbox and patient decision. Scope is `READ` or `DOWNLOAD`. |
| Grants | `GET /medical-records/access-grants/me`, `GET /medical-records/access-grants/durations`, `POST /medical-records/access-grants/{id}/revoke` | Patient grants with selected scope, version and expiry. |
| Patient audit | `GET /medical-records/{id}/access-history`, `GET /medical-records/access-history/me` | Patient-owned access and mutation history. |

## Stage 6 research

Paths use the `/api/v1` prefix. Lists support bounded `page` and `size` parameters. Proposal lists also accept `status` and a case-insensitive `search` across the project title, researcher name, and institution before pagination. Proposal changes and reviews require the current `expectedVersion`. Requests use the established bearer token and CSRF protections.

| Actor | Paths | Behavior |
| --- | --- | --- |
| Verified researcher | `GET /research/overview`, `POST /research/projects`, `GET /research/projects/me`, `GET/PUT /research/projects/{id}` | View operations and create, read, or revise owned proposals. |
| Verified researcher | `POST /research/projects/{id}/{submit,complete,cancel}`, `GET /research/projects/{id}/{versions,activity}` | Transition proposals and view versioned history. |
| Verified researcher | `POST /research/projects/{id}/cohort/preview`, `POST /research/projects/{id}/recruitment/start`, `GET /research/projects/{id}/participation-summary` | Read count bands and start one invitation batch for the reviewed version. |
| Patient | `GET /research/consent-requests/{me,id}`, `POST /research/consent-requests/{id}/{grant,decline}` | View invitations, affirm selected categories and optional export, or decline. |
| Patient | `GET /research/consents/{me,id}`, `POST /research/consents/{id}/withdraw`, `GET /research/consents/{id}/history` | View owned receipts and access history and withdraw an active grant. |
| Verified researcher | `GET /research/projects/{id}/datasets`, `POST /research/projects/{id}/datasets/generate`, `GET /research/dataset-jobs/{id}` | Queue a release and poll its job and metadata. |
| Verified researcher | `GET /research/datasets/{id}`, `GET /research/datasets/{id}/analytics`, `POST /research/datasets/{id}/exports`, `GET /research/exports/{id}/download` | Inspect metadata, read approved precomputed dimensions, and request and redeem a single-use aggregate CSV ticket. |
| Administrator | `GET /admin/research/projects`, `GET /admin/research/projects/{id}`, `POST /admin/research/projects/{id}/{approve,reject,request-changes,suspend}` | Review scope and record a reasoned educational decision. |
| Administrator | `GET /admin/research/projects/{id}/{versions,datasets,participation-summary}`, `GET /admin/research/{statistics,audit-events}` | Inspect project history and operational events. |

## Stage 7 system operations

The `/api/v1/admin/system` prefix provides `GET /health`, `/metrics`, `/cache/statistics`, `/outbox`, `/outbox/statistics`, `/events/failed`, and `/jobs`. Outbox and failed-event lists accept bounded `page` and `size`. `POST /events/{id}/replay` requires administrator authorization and CSRF and returns 202 only after the current replay eligibility check and audit insert. The Prometheus endpoint at `/api/v1/prometheus` also requires administrator authorization. The public liveness and readiness endpoints sit under `/api/v1/health`.

Selected operations return HTTP 429 and `Retry-After` when their configured budget is spent. Every API response carries a validated or generated `X-Correlation-ID`.
| Administration | `GET /admin/medical-records/{statistics,audit-events}`, `GET /admin/storage/{health,statistics}`, `GET` and `POST /admin/medical-record-categories`, `PUT /admin/medical-record-categories/{id}` | Operational counts, storage health and category management. |

Unauthenticated requests receive HTTP 401. Unauthorized identifiers receive HTTP 404 and prohibited role operations can return HTTP 403. Stale versions receive HTTP 409. Invalid file types receive HTTP 415, oversized requests HTTP 413 and unavailable storage HTTP 503. See [record access control](RECORD_ACCESS_CONTROL.md).
