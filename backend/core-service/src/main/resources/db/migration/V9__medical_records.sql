CREATE TABLE medical_record_categories (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    category_code varchar(40) NOT NULL UNIQUE,
    category_name varchar(120) NOT NULL,
    description varchar(500) NOT NULL DEFAULT '',
    active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

INSERT INTO medical_record_categories(category_code,category_name) VALUES
    ('PRESCRIPTION','Prescription'),('LAB_REPORT','Laboratory report'),('DIAGNOSTIC_REPORT','Diagnostic report'),
    ('CONSULTATION_NOTE','Consultation note'),('DISCHARGE_SUMMARY','Discharge summary'),
    ('VACCINATION_RECORD','Vaccination record'),('MEDICAL_IMAGE','Medical image'),
    ('MEDICAL_CERTIFICATE','Medical certificate'),('OTHER','Other');

ALTER TABLE appointments ADD CONSTRAINT appointment_clinical_participants UNIQUE(id,patient_id,doctor_id);

CREATE TABLE medical_records (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    patient_id uuid NOT NULL REFERENCES patient_profiles(user_id),
    created_by_user_id uuid NOT NULL REFERENCES users,
    author_doctor_id uuid REFERENCES doctor_profiles(user_id),
    appointment_id uuid,
    category_id uuid NOT NULL REFERENCES medical_record_categories,
    title varchar(180) NOT NULL,
    description varchar(2000) NOT NULL DEFAULT '',
    record_date date NOT NULL,
    source_type varchar(24) NOT NULL CHECK (source_type IN ('PATIENT_UPLOADED','DOCTOR_CREATED')),
    record_status varchar(16) NOT NULL CHECK (record_status IN ('DRAFT','ACTIVE','ARCHIVED','SUPERSEDED')),
    current_version_number integer NOT NULL CHECK (current_version_number>0),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (id,patient_id),
    UNIQUE (id,appointment_id,patient_id,author_doctor_id),
    FOREIGN KEY (appointment_id,patient_id,author_doctor_id) REFERENCES appointments(id,patient_id,doctor_id),
    CHECK ((source_type='PATIENT_UPLOADED' AND author_doctor_id IS NULL AND appointment_id IS NULL
            AND created_by_user_id=patient_id AND record_status IN ('ACTIVE','ARCHIVED'))
        OR (source_type='DOCTOR_CREATED' AND author_doctor_id IS NOT NULL AND appointment_id IS NOT NULL
            AND author_doctor_id=created_by_user_id))
);
CREATE INDEX medical_records_patient_date ON medical_records(patient_id,record_date DESC,id);
CREATE INDEX medical_records_patient_category ON medical_records(patient_id,category_id,record_date DESC,id);
CREATE INDEX medical_records_appointment ON medical_records(appointment_id,author_doctor_id);
CREATE UNIQUE INDEX medical_records_clinical_kind ON medical_records(appointment_id,category_id) WHERE source_type='DOCTOR_CREATED';

CREATE TABLE medical_record_versions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    medical_record_id uuid NOT NULL REFERENCES medical_records,
    version_number integer NOT NULL CHECK (version_number>0),
    title_snapshot varchar(180) NOT NULL,
    description_snapshot varchar(2000) NOT NULL,
    record_date_snapshot date NOT NULL,
    record_status_snapshot varchar(16) NOT NULL CHECK (record_status_snapshot IN ('DRAFT','ACTIVE','ARCHIVED','SUPERSEDED')),
    clinical_content_snapshot jsonb,
    created_by_user_id uuid NOT NULL REFERENCES users,
    change_reason varchar(500) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (medical_record_id,version_number),
    UNIQUE (id,medical_record_id)
);

ALTER TABLE medical_records ADD CONSTRAINT current_record_version
    FOREIGN KEY (id,current_version_number) REFERENCES medical_record_versions(medical_record_id,version_number)
    DEFERRABLE INITIALLY DEFERRED;

CREATE TABLE medical_record_documents (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    medical_record_version_id uuid NOT NULL REFERENCES medical_record_versions,
    storage_object_key varchar(96) UNIQUE,
    original_filename varchar(180) NOT NULL,
    safe_display_filename varchar(180) NOT NULL,
    content_type varchar(40) NOT NULL CHECK (content_type IN ('application/pdf','image/jpeg','image/png')),
    file_size bigint NOT NULL CHECK (file_size>0),
    checksum char(64) CHECK (checksum ~ '^[a-f0-9]{64}$'),
    document_status varchar(16) NOT NULL CHECK (document_status IN ('UPLOADING','QUARANTINED','AVAILABLE','REJECTED','FAILED','DELETED')),
    uploaded_by_user_id uuid NOT NULL REFERENCES users,
    failure_code varchar(40),
    scan_status varchar(24) CHECK (scan_status IN ('PASSED','DEVELOPMENT_BYPASS','UNAVAILABLE','REJECTED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    available_at timestamptz,
    CHECK ((document_status IN ('UPLOADING','QUARANTINED','AVAILABLE')) = (storage_object_key IS NOT NULL)),
    CHECK (document_status<>'AVAILABLE' OR (available_at IS NOT NULL AND checksum IS NOT NULL AND scan_status IN ('PASSED','DEVELOPMENT_BYPASS')))
);
CREATE INDEX medical_document_version ON medical_record_documents(medical_record_version_id,created_at,id);
CREATE INDEX medical_document_recovery ON medical_record_documents(updated_at,id) WHERE document_status IN ('UPLOADING','QUARANTINED');

CREATE TABLE medical_document_cleanup (
    storage_object_key varchar(96) PRIMARY KEY,
    queued_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE medical_record_access_requests (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    patient_id uuid NOT NULL REFERENCES patient_profiles(user_id),
    requesting_doctor_id uuid NOT NULL REFERENCES doctor_profiles(user_id),
    appointment_id uuid NOT NULL,
    requested_record_id uuid NOT NULL,
    requested_scope varchar(16) NOT NULL CHECK (requested_scope IN ('READ','DOWNLOAD')),
    access_purpose varchar(400) NOT NULL,
    request_status varchar(16) NOT NULL CHECK (request_status IN ('PENDING','APPROVED','REJECTED','CANCELLED','EXPIRED')),
    requested_at timestamptz NOT NULL DEFAULT now(),
    resolved_at timestamptz,
    FOREIGN KEY (appointment_id,patient_id,requesting_doctor_id) REFERENCES appointments(id,patient_id,doctor_id),
    FOREIGN KEY (requested_record_id,patient_id) REFERENCES medical_records(id,patient_id),
    UNIQUE (id,patient_id,requesting_doctor_id,requested_record_id),
    CHECK ((request_status='PENDING') = (resolved_at IS NULL))
);
CREATE UNIQUE INDEX medical_access_one_pending ON medical_record_access_requests(requesting_doctor_id,requested_record_id)
    WHERE request_status='PENDING';
CREATE INDEX medical_access_inbox ON medical_record_access_requests(patient_id,requested_at DESC,id);

CREATE TABLE medical_record_access_grants (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    patient_id uuid NOT NULL,
    doctor_id uuid NOT NULL REFERENCES doctor_profiles(user_id),
    medical_record_id uuid NOT NULL,
    access_request_id uuid NOT NULL UNIQUE,
    access_scope varchar(16) NOT NULL CHECK (access_scope IN ('READ','DOWNLOAD')),
    access_purpose varchar(400) NOT NULL,
    version_number integer NOT NULL,
    granted_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL CHECK (expires_at>granted_at),
    revoked_at timestamptz,
    grant_status varchar(16) NOT NULL CHECK (grant_status IN ('ACTIVE','REVOKED','EXPIRED')),
    FOREIGN KEY (medical_record_id,patient_id) REFERENCES medical_records(id,patient_id),
    FOREIGN KEY (medical_record_id,version_number) REFERENCES medical_record_versions(medical_record_id,version_number),
    FOREIGN KEY (access_request_id,patient_id,doctor_id,medical_record_id)
        REFERENCES medical_record_access_requests(id,patient_id,requesting_doctor_id,requested_record_id),
    CHECK ((grant_status='REVOKED') = (revoked_at IS NOT NULL))
);
CREATE INDEX medical_grants_doctor_record ON medical_record_access_grants(doctor_id,medical_record_id,expires_at DESC)
    WHERE grant_status='ACTIVE';
CREATE INDEX medical_grants_patient ON medical_record_access_grants(patient_id,granted_at DESC,id);
CREATE INDEX medical_grants_expiry ON medical_record_access_grants(expires_at) WHERE grant_status='ACTIVE';

CREATE TABLE consultation_notes (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    medical_record_id uuid NOT NULL UNIQUE,
    appointment_id uuid NOT NULL,
    doctor_id uuid NOT NULL,
    patient_id uuid NOT NULL,
    consultation_summary varchar(4000) NOT NULL,
    clinical_observations varchar(8000) NOT NULL DEFAULT '',
    follow_up_instructions varchar(4000) NOT NULL DEFAULT '',
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (medical_record_id,appointment_id,patient_id,doctor_id) REFERENCES medical_records(id,appointment_id,patient_id,author_doctor_id)
);

CREATE TABLE prescriptions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    medical_record_id uuid NOT NULL UNIQUE,
    appointment_id uuid NOT NULL,
    patient_id uuid NOT NULL,
    doctor_id uuid NOT NULL,
    prescription_status varchar(16) NOT NULL CHECK (prescription_status IN ('DRAFT','ISSUED','SUPERSEDED','CANCELLED')),
    instructions varchar(4000) NOT NULL DEFAULT '',
    issued_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (id,medical_record_id),
    FOREIGN KEY (medical_record_id,appointment_id,patient_id,doctor_id) REFERENCES medical_records(id,appointment_id,patient_id,author_doctor_id),
    CHECK (prescription_status <> 'ISSUED' OR issued_at IS NOT NULL)
);

CREATE TABLE prescription_items (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    prescription_id uuid NOT NULL,
    medical_record_id uuid NOT NULL,
    medical_record_version_id uuid NOT NULL,
    item_order integer NOT NULL CHECK (item_order BETWEEN 1 AND 30),
    medication_name varchar(160) NOT NULL,
    dosage varchar(80) NOT NULL,
    dosage_unit varchar(60) NOT NULL,
    frequency varchar(120) NOT NULL,
    duration varchar(120) NOT NULL,
    route varchar(80) NOT NULL,
    instructions varchar(500) NOT NULL DEFAULT '',
    UNIQUE (prescription_id,medical_record_version_id,item_order),
    FOREIGN KEY (prescription_id,medical_record_id) REFERENCES prescriptions(id,medical_record_id),
    FOREIGN KEY (medical_record_version_id,medical_record_id) REFERENCES medical_record_versions(id,medical_record_id)
);

CREATE TABLE medical_record_audit_events (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    actor_user_id uuid REFERENCES users,
    patient_id uuid REFERENCES patient_profiles(user_id),
    medical_record_id uuid REFERENCES medical_records,
    document_id uuid REFERENCES medical_record_documents,
    event_type varchar(40) NOT NULL,
    event_outcome varchar(16) NOT NULL CHECK (event_outcome IN ('SUCCESS','DENIED','FAILED')),
    purpose varchar(80) NOT NULL,
    correlation_id uuid NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX medical_audit_patient_time ON medical_record_audit_events(patient_id,occurred_at DESC,id);
CREATE INDEX medical_audit_record_time ON medical_record_audit_events(medical_record_id,occurred_at DESC,id);
CREATE INDEX medical_audit_event ON medical_record_audit_events(event_type,event_outcome);

ALTER TABLE notifications ALTER COLUMN type TYPE varchar(32);
ALTER TABLE notifications DROP CONSTRAINT notifications_type_check;
ALTER TABLE notifications ADD CONSTRAINT notifications_type_check CHECK (type IN (
    'BOOKING','CANCELLATION','RESCHEDULING','WAITLIST_OFFER','WAITLIST_EXPIRATION',
    'MEDICAL_RECORD_CREATED','PRESCRIPTION_ISSUED','RECORD_ACCESS_REQUESTED','RECORD_ACCESS_APPROVED',
    'RECORD_ACCESS_REJECTED','RECORD_ACCESS_REVOKED','RECORD_ACCESS_EXPIRED'
));
