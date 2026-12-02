# HealthBridge API

## Available

| Method and path | Result |
| --- | --- |
| `GET /api/v1/health` | Overall Spring Boot and PostgreSQL health. Normal results are HTTP 200 with `{"status":"UP"}` and HTTP 503 with `{"status":"DOWN"}`. |

The frontend calls the relative URL `/api/v1/health`. Vite forwards it to Spring Boot during local development.

## Identity endpoints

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
