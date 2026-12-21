CREATE TABLE users (
 id uuid PRIMARY KEY, email varchar(254) NOT NULL UNIQUE CHECK (email=lower(trim(email))),
 password_hash varchar(100) NOT NULL, role varchar(20) NOT NULL CHECK(role IN ('ADMIN','PATIENT','DOCTOR','RESEARCHER')),
 status varchar(20) NOT NULL CHECK(status IN ('ACTIVE','DISABLED')),
 created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE patient_profiles (user_id uuid PRIMARY KEY REFERENCES users, full_name varchar(120) NOT NULL, date_of_birth date, phone varchar(32), city varchar(120));
CREATE TABLE doctor_profiles (user_id uuid PRIMARY KEY REFERENCES users, full_name varchar(120) NOT NULL, specialization varchar(120) NOT NULL, registration_number varchar(120) NOT NULL UNIQUE, experience_years integer NOT NULL CHECK(experience_years BETWEEN 0 AND 80), verification_status varchar(16) NOT NULL DEFAULT 'PENDING' CHECK(verification_status IN ('PENDING','APPROVED','REJECTED')));
CREATE TABLE researcher_profiles (user_id uuid PRIMARY KEY REFERENCES users, full_name varchar(120) NOT NULL, institution varchar(120) NOT NULL, research_domain varchar(120) NOT NULL, verification_status varchar(16) NOT NULL DEFAULT 'PENDING' CHECK(verification_status IN ('PENDING','APPROVED','REJECTED')));
CREATE TABLE refresh_tokens (id uuid PRIMARY KEY, user_id uuid NOT NULL REFERENCES users, token_hash varchar(64) NOT NULL UNIQUE, expires_at timestamptz NOT NULL, created_at timestamptz NOT NULL DEFAULT now(), revoked boolean NOT NULL DEFAULT false);
CREATE INDEX refresh_owner ON refresh_tokens(user_id);
CREATE INDEX refresh_expiry ON refresh_tokens(expires_at);
CREATE TABLE administrator_actions (id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, actor uuid NOT NULL REFERENCES users, subject uuid NOT NULL REFERENCES users, action varchar(64) NOT NULL, created_at timestamptz NOT NULL DEFAULT now());
