
CREATE TABLE research_synthetic_participants (
    patient_id uuid PRIMARY KEY REFERENCES patient_profiles(user_id),
    region varchar(12) CHECK (region IN ('NORTH','SOUTH','EAST','WEST','CENTRAL'))
);

CREATE TABLE research_projects (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    researcher_id uuid NOT NULL REFERENCES researcher_profiles(user_id),
    status varchar(24) NOT NULL CHECK (status IN (
        'DRAFT','SUBMITTED','CHANGES_REQUESTED','APPROVED','ACTIVE','REJECTED','SUSPENDED','COMPLETED','EXPIRED','CANCELLED')),
    current_version int NOT NULL CHECK (current_version > 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    starts_at timestamptz,
    ends_at timestamptz,
    CHECK ((starts_at IS NULL) = (ends_at IS NULL)),
    CHECK (ends_at > starts_at)
);
CREATE INDEX research_projects_owner ON research_projects(researcher_id,updated_at DESC,id);

CREATE TABLE research_project_versions (
    project_id uuid NOT NULL REFERENCES research_projects(id),
    version int NOT NULL CHECK (version > 0),
    proposal jsonb NOT NULL CHECK (jsonb_typeof(proposal) = 'object'),
    researcher_name varchar(120) NOT NULL,
    institution varchar(120) NOT NULL,
    research_domain varchar(120) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (project_id,version)
);
ALTER TABLE research_projects ADD FOREIGN KEY(id,current_version)
    REFERENCES research_project_versions(project_id,version) DEFERRABLE INITIALLY DEFERRED;

CREATE TABLE research_reviews (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id uuid NOT NULL,
    version int NOT NULL,
    administrator_id uuid NOT NULL REFERENCES users(id),
    decision varchar(24) NOT NULL CHECK (decision IN ('APPROVED','REJECTED','CHANGES_REQUESTED','SUSPENDED')),
    notes varchar(1500) NOT NULL CHECK (length(trim(notes)) > 0),
    approved_scope text[] NOT NULL DEFAULT '{}',
    export_allowed boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (project_id,version) REFERENCES research_project_versions(project_id,version),
    UNIQUE (project_id,version,decision),
    CHECK ((decision = 'APPROVED') = (cardinality(approved_scope) > 0)),
    CHECK (NOT export_allowed OR decision = 'APPROVED')
);

CREATE TABLE research_consent_requests (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id uuid NOT NULL,
    version int NOT NULL,
    patient_id uuid NOT NULL REFERENCES research_synthetic_participants(patient_id),
    status varchar(12) NOT NULL CHECK (status IN ('PENDING','GRANTED','DECLINED','EXPIRED')),
    requested_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    resolved_at timestamptz,
    FOREIGN KEY (project_id,version) REFERENCES research_project_versions(project_id,version),
    UNIQUE (project_id,version,patient_id),
    UNIQUE (id,project_id,version,patient_id),
    CHECK ((status = 'PENDING') = (resolved_at IS NULL))
);
CREATE INDEX research_requests_patient ON research_consent_requests(patient_id,requested_at DESC,id);

CREATE TABLE research_consents (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    request_id uuid NOT NULL UNIQUE,
    project_id uuid NOT NULL,
    version int NOT NULL,
    patient_id uuid NOT NULL,
    status varchar(12) NOT NULL CHECK (status IN ('GRANTED','DECLINED','WITHDRAWN','EXPIRED')),
    scope text[] NOT NULL,
    notice_version int NOT NULL CHECK (notice_version > 0),
    export_allowed boolean NOT NULL,
    decided_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    withdrawn_at timestamptz,
    FOREIGN KEY (request_id,project_id,version,patient_id)
        REFERENCES research_consent_requests(id,project_id,version,patient_id),
    UNIQUE (id,project_id,version),
    CHECK ((status = 'WITHDRAWN') = (withdrawn_at IS NOT NULL)),
    CHECK ((status = 'DECLINED') = (cardinality(scope) = 0)),
    CHECK (NOT export_allowed OR cardinality(scope) > 0)
);
CREATE INDEX research_consents_project ON research_consents(project_id,version,status,expires_at);

CREATE TABLE research_datasets (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id uuid NOT NULL,
    project_version int NOT NULL,
    dataset_version int NOT NULL CHECK (dataset_version > 0),
    status varchar(16) NOT NULL CHECK (status IN ('GENERATING','AVAILABLE','INVALIDATED','EXPIRED','FAILED')),
    scope text[] NOT NULL CHECK (cardinality(scope) > 0),
    export_allowed boolean NOT NULL,
    generated_at timestamptz,
    expires_at timestamptz,
    object_key text UNIQUE,
    checksum varchar(64),
    release_summary jsonb,
    purged_at timestamptz,
    FOREIGN KEY (project_id,project_version) REFERENCES research_project_versions(project_id,version),
    UNIQUE (project_id,dataset_version),
    UNIQUE (id,project_id,project_version),
    CHECK (status <> 'AVAILABLE' OR (object_key IS NOT NULL AND checksum IS NOT NULL AND generated_at IS NOT NULL AND expires_at IS NOT NULL))
);

CREATE TABLE research_dataset_members (
    dataset_id uuid NOT NULL,
    project_id uuid NOT NULL,
    project_version int NOT NULL,
    consent_id uuid NOT NULL,
    PRIMARY KEY (dataset_id,consent_id),
    FOREIGN KEY (dataset_id,project_id,project_version) REFERENCES research_datasets(id,project_id,project_version),
    FOREIGN KEY (consent_id,project_id,project_version) REFERENCES research_consents(id,project_id,version)
);
CREATE INDEX research_dataset_member_consent ON research_dataset_members(consent_id,dataset_id);

CREATE TABLE research_dataset_jobs (
    dataset_id uuid PRIMARY KEY REFERENCES research_datasets(id),
    status varchar(12) NOT NULL CHECK (status IN ('PENDING','RUNNING','COMPLETED','FAILED','CANCELLED')),
    requested_at timestamptz NOT NULL DEFAULT now(),
    started_at timestamptz,
    finished_at timestamptz,
    failure_code varchar(32)
);
CREATE INDEX research_dataset_job_queue ON research_dataset_jobs(requested_at) WHERE status = 'PENDING';
CREATE UNIQUE INDEX research_one_generation ON research_datasets(project_id) WHERE status = 'GENERATING';

CREATE TABLE research_exports (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    dataset_id uuid NOT NULL REFERENCES research_datasets(id),
    researcher_id uuid NOT NULL REFERENCES researcher_profiles(user_id),
    requested_at timestamptz NOT NULL DEFAULT now(),
    downloaded_at timestamptz
);
CREATE INDEX research_export_limit ON research_exports(researcher_id,requested_at DESC);

-- No foreign keys here so a denied request can be audited independently of a locked or rolled-back operation.
CREATE TABLE research_audit (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    actor_id uuid,
    project_id uuid,
    resource_id uuid,
    event varchar(40) NOT NULL,
    outcome varchar(12) NOT NULL CHECK (outcome IN ('SUCCESS','DENIED','FAILED')),
    correlation_id uuid NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX research_audit_project ON research_audit(project_id,occurred_at DESC,id);
CREATE INDEX research_audit_resource ON research_audit(resource_id,occurred_at DESC,id);

ALTER TABLE notifications ALTER COLUMN type TYPE varchar(40);
ALTER TABLE notifications DROP CONSTRAINT notifications_type_check;
ALTER TABLE notifications ADD CONSTRAINT notifications_type_check CHECK (type IN (
    'BOOKING','CANCELLATION','RESCHEDULING','WAITLIST_OFFER','WAITLIST_EXPIRATION',
    'MEDICAL_RECORD_CREATED','PRESCRIPTION_ISSUED','RECORD_ACCESS_REQUESTED','RECORD_ACCESS_APPROVED',
    'RECORD_ACCESS_REJECTED','RECORD_ACCESS_REVOKED','RECORD_ACCESS_EXPIRED',
    'RESEARCH_PROPOSAL_SUBMITTED','RESEARCH_PROPOSAL_APPROVED','RESEARCH_PROPOSAL_REJECTED',
    'RESEARCH_CHANGES_REQUESTED','RESEARCH_CONSENT_REQUESTED','RESEARCH_DATASET_READY',
    'RESEARCH_DATASET_INVALIDATED','RESEARCH_PROJECT_SUSPENDED','RESEARCH_PROJECT_EXPIRED'
));
