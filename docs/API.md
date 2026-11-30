# HealthBridge API

## Available

| Method and path | Result |
| --- | --- |
| `GET /api/v1/health` | Overall Spring Boot and PostgreSQL health. Normal results are HTTP 200 with `{"status":"UP"}` and HTTP 503 with `{"status":"DOWN"}`. |

The frontend calls the relative URL `/api/v1/health`. Vite forwards it to Spring Boot during local development.

## Planned discovery endpoints

Paths below use the `/api/v1` prefix. Identity and role prerequisites are listed in the [architecture plan](ARCHITECTURE.md#stage-2-implementation-plan).

| Area | Proposed endpoints |
| --- | --- |
| Doctor discovery | `GET /doctors`, `GET /doctors/{doctorId}`, `GET /doctors/{doctorId}/affiliations`, `GET /doctors/{doctorId}/schedules` |
| Hospital discovery | `GET /hospitals`, `GET /hospitals/{hospitalId}`, `GET /hospitals/{hospitalId}/doctors` |
| Specializations and matching | `GET /specializations`, `POST /discovery/match` |
| Doctor management | `PUT /doctors/me/professional-profile`, `GET` and `POST /doctors/me/affiliations`, `POST /doctors/me/schedules`, `PUT` and `DELETE /doctors/me/schedules/{scheduleId}`, `POST /doctors/me/schedule-exceptions` |
| Hospital administration | `GET` and `POST /admin/hospitals`, `PUT /admin/hospitals/{hospitalId}`, `PATCH /admin/hospitals/{hospitalId}/status`, `PATCH /admin/hospitals/{hospitalId}/verification` |
| Catalog and affiliation administration | `POST /admin/specializations`, `PUT /admin/specializations/{specializationId}`, `GET /admin/affiliations`, `PATCH /admin/affiliations/{affiliationId}/verification` |

Doctor search combines name, specialty, hospital, city, fee range, minimum experience, mode, language, and consultation day. Hospital search combines name, city, and specialization. Bound page sizes, allowlist sort keys, return empty pages for valid unmatched queries, and make identifiers the last sort key. Use allowlisted public DTOs and consistent error responses. Maintain Springdoc/OpenAPI alongside the implemented controllers.
