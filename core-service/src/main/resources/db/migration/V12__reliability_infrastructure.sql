
CREATE TABLE cache_generations (
    namespace varchar(24) PRIMARY KEY,
    generation bigint NOT NULL DEFAULT 0
);
INSERT INTO cache_generations(namespace) VALUES ('directory'), ('insurance'), ('medical');
CREATE FUNCTION bump_cache_generation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE cache_generations SET generation=generation+1 WHERE namespace=TG_ARGV[0];
    RETURN NULL;
END;
$$;

CREATE TRIGGER cache_doctor AFTER INSERT OR UPDATE OR DELETE ON doctor_profiles
    FOR EACH STATEMENT EXECUTE FUNCTION bump_cache_generation('directory');
CREATE TRIGGER cache_doctor_users AFTER UPDATE OF status ON users
    FOR EACH STATEMENT EXECUTE FUNCTION bump_cache_generation('directory');
CREATE TRIGGER cache_hospital AFTER INSERT OR UPDATE OR DELETE ON hospitals
    FOR EACH STATEMENT EXECUTE FUNCTION bump_cache_generation('directory');
CREATE TRIGGER cache_affiliation AFTER INSERT OR UPDATE OR DELETE ON doctor_hospital_affiliations
    FOR EACH STATEMENT EXECUTE FUNCTION bump_cache_generation('directory');
CREATE TRIGGER cache_specialization AFTER INSERT OR UPDATE OR DELETE ON specializations
    FOR EACH STATEMENT EXECUTE FUNCTION bump_cache_generation('directory');
CREATE TRIGGER cache_doctor_specialization AFTER INSERT OR UPDATE OR DELETE ON doctor_specializations
    FOR EACH STATEMENT EXECUTE FUNCTION bump_cache_generation('directory');
CREATE TRIGGER cache_insurers AFTER INSERT OR UPDATE OR DELETE ON insurance_providers
    FOR EACH STATEMENT EXECUTE FUNCTION bump_cache_generation('insurance');
CREATE TRIGGER cache_plans AFTER INSERT OR UPDATE OR DELETE ON insurance_plans
    FOR EACH STATEMENT EXECUTE FUNCTION bump_cache_generation('insurance');
CREATE TRIGGER cache_medical_categories AFTER INSERT OR UPDATE OR DELETE ON medical_record_categories
    FOR EACH STATEMENT EXECUTE FUNCTION bump_cache_generation('medical');

CREATE TABLE rate_limit_fallback (
    key_hash varchar(64) NOT NULL,
    window_start bigint NOT NULL,
    request_count int NOT NULL,
    expires_at timestamptz NOT NULL,
    PRIMARY KEY (key_hash,window_start)
);
CREATE INDEX rate_limit_fallback_expiration ON rate_limit_fallback(expires_at);

CREATE TABLE outbox_events (
    id uuid PRIMARY KEY,
    event_type varchar(64) NOT NULL,
    schema_version int NOT NULL CHECK (schema_version > 0),
    aggregate_type varchar(32) NOT NULL,
    aggregate_id uuid NOT NULL,
    aggregate_version bigint,
    routing_key varchar(100) NOT NULL,
    correlation_id uuid NOT NULL,
    causation_id uuid,
    status varchar(12) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','PROCESSING','PUBLISHED','FAILED')),
    attempt_count int NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    next_attempt_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    claim_token uuid,
    lease_until timestamptz,
    published_at timestamptz,
    last_error_code varchar(40),
    CHECK ((status = 'PROCESSING') = (claim_token IS NOT NULL AND lease_until IS NOT NULL))
);
CREATE INDEX outbox_ready ON outbox_events(next_attempt_at,id) WHERE status='PENDING';
CREATE INDEX outbox_abandoned ON outbox_events(lease_until,id) WHERE status='PROCESSING';
CREATE INDEX outbox_retention ON outbox_events(published_at,id) WHERE status='PUBLISHED';
CREATE INDEX outbox_aggregate_route ON outbox_events(aggregate_id,routing_key);

CREATE TABLE notification_intents (
    event_id uuid PRIMARY KEY REFERENCES outbox_events ON DELETE CASCADE,
    recipient_id uuid NOT NULL REFERENCES users,
    notification_type varchar(40) NOT NULL,
    title varchar(160) NOT NULL,
    message varchar(500) NOT NULL,
    resource_id uuid NOT NULL,
    created_at timestamptz NOT NULL
);
CREATE TABLE processed_events (
    event_id uuid NOT NULL REFERENCES outbox_events ON DELETE CASCADE,
    consumer_name varchar(32) NOT NULL,
    processed_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (event_id,consumer_name)
);
CREATE TABLE failed_event_deliveries (
    event_id uuid NOT NULL REFERENCES outbox_events ON DELETE CASCADE,
    consumer_name varchar(32) NOT NULL,
    attempts int NOT NULL CHECK (attempts>0),
    failure_code varchar(40) NOT NULL,
    failed_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    replayed_at timestamptz,
    PRIMARY KEY(event_id,consumer_name)
);
CREATE TABLE event_replay_audit (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id uuid NOT NULL,
    administrator_id uuid NOT NULL REFERENCES users,
    correlation_id uuid NOT NULL,
    replayed_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE TABLE scheduled_job_leases (
    name varchar(48) PRIMARY KEY,
    token uuid NOT NULL,
    expires_at timestamptz NOT NULL
);

ALTER TABLE research_dataset_jobs
    ADD COLUMN claim_token uuid,
    ADD COLUMN lease_until timestamptz,
    ADD COLUMN attempt_count int NOT NULL DEFAULT 0 CHECK (attempt_count>=0);
CREATE TABLE research_object_cleanup (
    object_key text PRIMARY KEY,
    remove_after timestamptz NOT NULL
);
