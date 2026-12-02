CREATE TABLE hospitals (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(), name varchar(160) NOT NULL, city varchar(120) NOT NULL,
 address varchar(240) NOT NULL, zone varchar(80) NOT NULL, active boolean NOT NULL DEFAULT true,
 verification_status varchar(16) NOT NULL DEFAULT 'PENDING' CHECK(verification_status IN ('PENDING','APPROVED','REJECTED'))
);
CREATE TABLE specializations (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), name varchar(120) NOT NULL, active boolean NOT NULL DEFAULT true);
CREATE UNIQUE INDEX specialization_name ON specializations(lower(name));
INSERT INTO specializations(name) VALUES ('General Medicine'),('Orthopedics'),('Dermatology'),('ENT'),('Ophthalmology');
INSERT INTO specializations(name) SELECT DISTINCT ON(lower(specialization)) specialization FROM doctor_profiles ON CONFLICT DO NOTHING;
CREATE TABLE doctor_specializations (doctor_id uuid REFERENCES doctor_profiles(user_id), specialization_id uuid REFERENCES specializations, PRIMARY KEY(doctor_id,specialization_id));
INSERT INTO doctor_specializations SELECT d.user_id,s.id FROM doctor_profiles d JOIN specializations s ON lower(s.name)=lower(d.specialization);
CREATE FUNCTION link_registration_specialty() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='UPDATE' THEN
        DELETE FROM doctor_specializations ds USING specializations s
        WHERE ds.doctor_id=NEW.user_id AND ds.specialization_id=s.id AND lower(s.name)=lower(OLD.specialization);
    END IF;
    INSERT INTO doctor_specializations SELECT NEW.user_id,id FROM specializations
    WHERE active AND lower(name)=lower(NEW.specialization) ON CONFLICT DO NOTHING;
    RETURN NEW;
END $$;
CREATE TRIGGER registration_specialty AFTER INSERT ON doctor_profiles
FOR EACH ROW EXECUTE FUNCTION link_registration_specialty();
CREATE TRIGGER edited_specialty AFTER UPDATE OF specialization ON doctor_profiles
FOR EACH ROW WHEN (OLD.specialization IS DISTINCT FROM NEW.specialization) EXECUTE FUNCTION link_registration_specialty();
CREATE TABLE specialization_keywords(term varchar(80) NOT NULL, specialization_id uuid REFERENCES specializations, PRIMARY KEY(term,specialization_id));
INSERT INTO specialization_keywords SELECT term,s.id FROM (VALUES ('joint pain','Orthopedics'),('knee pain','Orthopedics'),('skin rash','Dermatology'),('rash','Dermatology'),('hearing','ENT'),('hearing problems','ENT'),('blurred vision','Ophthalmology')) AS k(term,name) JOIN specializations s USING(name);
ALTER TABLE doctor_profiles ADD COLUMN bio varchar(1000) NOT NULL DEFAULT '', ADD COLUMN languages varchar(200) NOT NULL DEFAULT '', ADD COLUMN schedule_zone varchar(80) NOT NULL DEFAULT 'Asia/Kolkata';
CREATE TABLE doctor_hospital_affiliations (id uuid PRIMARY KEY DEFAULT gen_random_uuid(),doctor_id uuid NOT NULL REFERENCES doctor_profiles(user_id),hospital_id uuid NOT NULL REFERENCES hospitals,
 fee numeric(12,2) NOT NULL CHECK(fee>=0),mode varchar(16) NOT NULL CHECK(mode IN ('IN_PERSON','VIDEO','BOTH')),
 active boolean NOT NULL DEFAULT true, verification_status varchar(16) NOT NULL DEFAULT 'PENDING' CHECK(verification_status IN ('PENDING','APPROVED','REJECTED')), UNIQUE(doctor_id,hospital_id));
CREATE TABLE doctor_schedules(id uuid PRIMARY KEY DEFAULT gen_random_uuid(), affiliation_id uuid NOT NULL REFERENCES doctor_hospital_affiliations,
 weekday integer NOT NULL CHECK(weekday BETWEEN 1 AND 7),start_time time NOT NULL,end_time time NOT NULL,duration_minutes integer NOT NULL CHECK(duration_minutes>0), CHECK(end_time-start_time>=duration_minutes*interval '1 minute'));
CREATE TABLE doctor_schedule_exceptions(id uuid PRIMARY KEY DEFAULT gen_random_uuid(),schedule_id uuid NOT NULL REFERENCES doctor_schedules ON DELETE CASCADE,
 from_date date NOT NULL,to_date date NOT NULL,CHECK(to_date>=from_date));
CREATE INDEX affiliation_hospital ON doctor_hospital_affiliations(hospital_id);
CREATE INDEX schedule_affiliation_day ON doctor_schedules(affiliation_id,weekday);
CREATE INDEX exception_schedule_dates ON doctor_schedule_exceptions(schedule_id,from_date,to_date);
CREATE INDEX hospital_city ON hospitals(lower(city));
CREATE VIEW discoverable_affiliations AS
 SELECT a.id affiliation_id,d.user_id doctor_id,d.full_name doctor_name,d.experience_years,d.bio,d.languages,d.schedule_zone,
 h.id hospital_id,h.name hospital_name,h.city,h.address,h.zone hospital_zone,a.fee,a.mode,
 COALESCE((SELECT string_agg(s.name,', ' ORDER BY s.name) FROM doctor_specializations ds JOIN specializations s ON s.id=ds.specialization_id WHERE ds.doctor_id=d.user_id AND s.active),'') specialties
 FROM doctor_hospital_affiliations a JOIN doctor_profiles d ON d.user_id=a.doctor_id JOIN users u ON u.id=d.user_id
 JOIN hospitals h ON h.id=a.hospital_id WHERE u.status='ACTIVE' AND d.verification_status='APPROVED' AND a.active AND a.verification_status='APPROVED' AND h.active AND h.verification_status='APPROVED';
