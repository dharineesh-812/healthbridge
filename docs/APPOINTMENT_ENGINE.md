# Appointment engine

## Slot publication

`SlotService` splits each approved recurring schedule into full consultation intervals. Recurrence and leave use the doctor's configured IANA schedule zone. The booking calendar and date filters display each hospital's IANA time zone. Publication skips past starts, whole-doctor leave, schedule exceptions, nonexistent or ambiguous local times, and intervals whose endpoints straddle a daylight-saving offset change. The service uses an injectable UTC `Clock` and persists instants as PostgreSQL `timestamptz`.

Generation runs in one transaction per doctor. It blocks obsolete unbooked slots and withdraws invalid waiting list offers, reopens eligible previously blocked rows, and preserves booked slots. If a revised schedule overlaps a booked slot, the booked slot keeps its interval and the generator skips the overlapping replacement. Schedule removal retires the source row and preserves appointment links. Booking and rescheduling re-evaluate exact interval eligibility and current provider status under lock, including during the time between a schedule edit and the next generation run.

## Transactions and locks

The service uses Spring transactions and parameterized PostgreSQL statements. Writers follow this order when the operation uses the corresponding records:

1. The patient account row with `FOR NO KEY UPDATE` for patient mutations. A booking or offer acceptance then locks any existing idempotency record for the user, operation and key.
2. The doctor profile row with `FOR NO KEY UPDATE`, then the doctor account row with `FOR SHARE`. The doctor profile lock serializes schedule, exception and slot writers. Administrators who update doctor credentials acquire the same row through the update.
3. The hospital and affiliation rows with `FOR SHARE`. Hospital or affiliation edits and deactivation acquire conflicting write locks. The transaction rechecks the verified affiliation view after taking those locks.
4. Appointment slot rows with `FOR UPDATE`. Rescheduling locks both slots ordered by UUID. Appointment mutations then lock the appointment row. Waiting list operations use the locked slot as their serialization point.

The patient lock orders overlapping booking attempts even when they target different doctors. A partial unique index protects active appointments per slot. A GiST exclusion constraint also rejects overlapping active intervals per patient. A second exclusion constraint prevents overlap between active slots for one doctor across all affiliations. Composite foreign keys tie the persisted appointment interval and provider together. Intervals are half-open to allow adjacent consultations.

Each booking commits the appointment, slot state, history, notifications and original response together. A database lock timeout or deadlock rolls back the transaction and returns a retryable conflict when translated as a locking error. Rescheduling validates the replacement before updating the same appointment and retains the reference. It refreshes the fee from the same affiliation, releases the original slot, processes its waiting list and records both slot IDs in history within the same transaction.

## Idempotency

Booking and offer acceptance require `Idempotency-Key`. The server hashes the accepted request DTO with SHA-256, scopes the key to the caller and operation, and stores the original HTTP 201 response body. An identical replay returns the saved response even after a later appointment update. A different accepted payload returns HTTP 409. The patient row lock serializes insert and replay, and a unique constraint protects the key. The processing row and successful response reside in the same transaction. The expiry job removes old rows in bounded batches using `SKIP LOCKED`.

## Appointment states

| From | To | Actor and timing |
| --- | --- | --- |
| New | `CONFIRMED` | A patient books an available slot or accepts their reserved slot before expiry. |
| `CONFIRMED` | `CONFIRMED` | Patient reschedules within the same affiliation, before the patient change cutoff. |
| `CONFIRMED` | `CANCELLED` | Patient before the change cutoff, or assigned doctor or administrator before the consultation ends. |
| `CONFIRMED` | `CHECKED_IN` | Assigned doctor within the check-in window through the consultation end, exclusive. |
| `CHECKED_IN` | `COMPLETED` | Assigned doctor once the consultation starts. |
| `CONFIRMED` | `NO_SHOW` | Assigned doctor once the consultation ends. |

Repeating a cancellation returns the existing cancelled appointment and preserves its original history and offer. A cancelled or rescheduled slot becomes blocked if it is no longer valid. Notifications are stored for the participants and omit consultation and cancellation reasons.

## Waiting list

Patients join a future occupied slot. On release, eligible active patients are considered by `joined_at`, then entry UUID. The first eligible patient with no existing time conflict receives the offer and the slot becomes `RESERVED_FOR_WAITLIST`. Acceptance confirms ownership, verifies expiry against the same clock, rechecks eligibility and creates the appointment transactionally. Declining or expiring the offer advances to the next eligible patient. When no eligible patient remains, the slot returns to `AVAILABLE`. A past or invalid slot becomes `BLOCKED` instead.

## Configuration

| Spring property | Default |
| --- | --- |
| `healthbridge.appointments.window-days` | 30 calendar days, including the current day in the doctor's schedule zone |
| `healthbridge.appointments.generation-interval-ms` | 60000 |
| `healthbridge.appointments.expiration-interval-ms` | 15000 |
| `healthbridge.appointments.offer-window` | `PT10M`, capped at slot start |
| `healthbridge.appointments.idempotency-retention` | `P1D` |
| `healthbridge.appointments.patient-change-cutoff` | `PT0S` |
| `healthbridge.appointments.check-in-window` | `PT30M` |
| `healthbridge.appointments.scheduling-enabled` | `true` |

Administrators can run generation on demand. The local development stack uses INR and keeps generated and historical slots in PostgreSQL. The waiting list displays queue status and offer expiry. Eligibility can change as other appointments are created or cancelled. Video consultations require a separate conferencing service. The rolling scheduler scans participating doctors, so publication throughput depends on provider count and schedule density.

## Concurrency evidence

PostgreSQL 17 Testcontainers received 100 concurrent HTTP booking requests from distinct patients using `ExecutorService` and `CountDownLatch`. Results were one HTTP 201, 99 HTTP 409 slot conflicts, one active appointment and a final `BOOKED` slot. Twelve concurrent identical requests from one patient received the same HTTP 201 response and produced one database appointment. Additional tests cover overlapping patient requests across doctors, competing reschedules, offer expiration and acceptance, ownership, and transaction rollback. See [project status](PROJECT_STATUS.md) for the running application and browser checks.
