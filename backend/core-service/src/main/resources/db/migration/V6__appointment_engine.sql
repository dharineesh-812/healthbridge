CREATE EXTENSION IF NOT EXISTS btree_gist;

ALTER TABLE doctor_schedules ADD COLUMN active boolean NOT NULL DEFAULT true;
ALTER TABLE doctor_schedules ADD UNIQUE (id, affiliation_id);
ALTER TABLE doctor_hospital_affiliations ADD UNIQUE (id, doctor_id);

CREATE TABLE appointment_slots (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    doctor_id uuid NOT NULL,
    affiliation_id uuid NOT NULL,
    schedule_id uuid NOT NULL,
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL CHECK (ends_at > starts_at),
    status varchar(24) NOT NULL CHECK (status IN ('AVAILABLE','BOOKED','BLOCKED','RESERVED_FOR_WAITLIST')),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    FOREIGN KEY (affiliation_id, doctor_id) REFERENCES doctor_hospital_affiliations (id, doctor_id),
    FOREIGN KEY (schedule_id, affiliation_id) REFERENCES doctor_schedules (id, affiliation_id),
    UNIQUE (schedule_id, starts_at, ends_at),
    UNIQUE (id, affiliation_id, doctor_id, starts_at, ends_at),
    EXCLUDE USING gist (doctor_id WITH =, tstzrange(starts_at, ends_at, '[)') WITH &&)
        WHERE (status <> 'BLOCKED')
);
CREATE INDEX slot_affiliation_date ON appointment_slots (affiliation_id, starts_at, id);
CREATE INDEX slot_doctor_date ON appointment_slots (doctor_id, starts_at, id);

CREATE TABLE appointments (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    reference varchar(40) NOT NULL UNIQUE,
    patient_id uuid NOT NULL REFERENCES patient_profiles (user_id),
    doctor_id uuid NOT NULL,
    affiliation_id uuid NOT NULL,
    slot_id uuid NOT NULL,
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL CHECK (ends_at > starts_at),
    mode varchar(12) NOT NULL CHECK (mode IN ('IN_PERSON','VIDEO')),
    fee numeric(12,2) NOT NULL CHECK (fee >= 0),
    currency varchar(3) NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    reason varchar(500),
    status varchar(16) NOT NULL CHECK (status IN ('CONFIRMED','CHECKED_IN','COMPLETED','CANCELLED','NO_SHOW')),
    cancellation_reason varchar(500),
    cancellation_actor uuid REFERENCES users,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    CHECK ((status = 'CANCELLED') = (cancellation_actor IS NOT NULL AND cancellation_reason IS NOT NULL)),
    FOREIGN KEY (slot_id, affiliation_id, doctor_id, starts_at, ends_at)
        REFERENCES appointment_slots (id, affiliation_id, doctor_id, starts_at, ends_at),
    EXCLUDE USING gist (patient_id WITH =, tstzrange(starts_at, ends_at, '[)') WITH &&)
        WHERE (status IN ('CONFIRMED','CHECKED_IN'))
);
CREATE UNIQUE INDEX appointment_active_slot ON appointments (slot_id) WHERE status IN ('CONFIRMED','CHECKED_IN');
CREATE INDEX appointment_patient_history ON appointments (patient_id, starts_at, id);
CREATE INDEX appointment_doctor_history ON appointments (doctor_id, starts_at, id);
CREATE INDEX appointment_status_date ON appointments (status, starts_at, id);

CREATE TABLE appointment_status_history (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    appointment_id uuid NOT NULL REFERENCES appointments,
    actor_id uuid NOT NULL REFERENCES users,
    previous_status varchar(16) CHECK (previous_status IN ('CONFIRMED','CHECKED_IN','COMPLETED','CANCELLED','NO_SHOW')),
    status varchar(16) NOT NULL CHECK (status IN ('CONFIRMED','CHECKED_IN','COMPLETED','CANCELLED','NO_SHOW')),
    previous_slot_id uuid REFERENCES appointment_slots,
    slot_id uuid NOT NULL REFERENCES appointment_slots,
    created_at timestamptz NOT NULL
);
CREATE INDEX appointment_history_order ON appointment_status_history (appointment_id, created_at, id);

CREATE TABLE waitlist_entries (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    patient_id uuid NOT NULL REFERENCES patient_profiles (user_id),
    slot_id uuid NOT NULL REFERENCES appointment_slots,
    status varchar(10) NOT NULL CHECK (status IN ('WAITING','OFFERED','ACCEPTED','EXPIRED','CANCELLED')),
    joined_at timestamptz NOT NULL,
    offer_expires_at timestamptz,
    updated_at timestamptz NOT NULL,
    CHECK (status NOT IN ('OFFERED','ACCEPTED','EXPIRED') OR offer_expires_at IS NOT NULL)
);
CREATE UNIQUE INDEX waitlist_patient_active ON waitlist_entries (patient_id, slot_id) WHERE status IN ('WAITING','OFFERED');
CREATE UNIQUE INDEX waitlist_one_offer ON waitlist_entries (slot_id) WHERE status = 'OFFERED';
CREATE INDEX waitlist_fifo ON waitlist_entries (slot_id, joined_at, id) WHERE status = 'WAITING';
CREATE INDEX waitlist_expiration ON waitlist_entries (offer_expires_at, slot_id) WHERE status = 'OFFERED';
CREATE INDEX waitlist_patient_history ON waitlist_entries (patient_id, joined_at, id);

CREATE TABLE idempotency_records (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES users,
    operation varchar(30) NOT NULL CHECK (operation IN ('BOOK','ACCEPT_OFFER')),
    request_key varchar(128) NOT NULL,
    request_fingerprint char(64) NOT NULL,
    status varchar(12) NOT NULL CHECK (status IN ('PROCESSING','SUCCEEDED')),
    appointment_id uuid REFERENCES appointments,
    response jsonb,
    created_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL CHECK (expires_at > created_at),
    CHECK ((status = 'SUCCEEDED') = (appointment_id IS NOT NULL AND response IS NOT NULL)),
    UNIQUE (user_id, operation, request_key)
);
CREATE INDEX idempotency_expiration ON idempotency_records (expires_at);

CREATE TABLE notifications (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    recipient_id uuid NOT NULL REFERENCES users,
    type varchar(24) NOT NULL CHECK (type IN ('BOOKING','CANCELLATION','RESCHEDULING','WAITLIST_OFFER','WAITLIST_EXPIRATION')),
    title varchar(120) NOT NULL,
    message varchar(300) NOT NULL,
    resource_id uuid NOT NULL,
    is_read boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL
);
CREATE INDEX notification_recipient_date ON notifications (recipient_id, created_at DESC, id);
CREATE INDEX notification_unread ON notifications (recipient_id) WHERE NOT is_read;
