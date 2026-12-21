ALTER TABLE hospitals
 ADD COLUMN hospital_type varchar(80) NOT NULL DEFAULT 'General',
 ADD COLUMN description varchar(1000) NOT NULL DEFAULT '',
 ADD COLUMN contact_phone varchar(32),
 ADD COLUMN contact_email varchar(254),
 ADD COLUMN latitude numeric(9,6) CHECK(latitude BETWEEN -90 AND 90),
 ADD COLUMN longitude numeric(9,6) CHECK(longitude BETWEEN -180 AND 180),
 ADD CONSTRAINT hospital_coordinate_pair CHECK((latitude IS NULL)=(longitude IS NULL));
CREATE TABLE provider_review_history (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, actor uuid NOT NULL REFERENCES users,
 hospital_id uuid REFERENCES hospitals, affiliation_id uuid REFERENCES doctor_hospital_affiliations,
 decision varchar(16) NOT NULL CHECK(decision IN ('APPROVED','REJECTED')),
 created_at timestamptz NOT NULL DEFAULT now(), CHECK(num_nonnulls(hospital_id,affiliation_id)=1)
);
