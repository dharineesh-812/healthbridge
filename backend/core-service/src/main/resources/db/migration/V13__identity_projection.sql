-- The existing users row preserves healthcare foreign keys. Legacy credentials are retained
-- for the controlled rollback window; new identity events never write password hashes.
ALTER TABLE users ALTER COLUMN password_hash DROP NOT NULL;
ALTER TABLE users ADD COLUMN identity_version bigint NOT NULL DEFAULT 0 CHECK (identity_version >= 0);
ALTER TABLE users ADD COLUMN identity_synced_at timestamptz;

CREATE TABLE identity_projection_events (
    event_id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES users(id),
    identity_version bigint NOT NULL CHECK (identity_version > 0),
    processed_at timestamptz NOT NULL DEFAULT now()
);
