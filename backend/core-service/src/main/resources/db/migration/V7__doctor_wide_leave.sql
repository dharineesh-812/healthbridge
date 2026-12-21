ALTER TABLE doctor_schedule_exceptions ALTER COLUMN schedule_id DROP NOT NULL;
ALTER TABLE doctor_schedule_exceptions ADD COLUMN doctor_id uuid REFERENCES doctor_profiles (user_id);
ALTER TABLE doctor_schedule_exceptions ADD CONSTRAINT leave_scope_check
    CHECK ((schedule_id IS NULL) <> (doctor_id IS NULL));
CREATE INDEX exception_doctor_dates ON doctor_schedule_exceptions (doctor_id, from_date, to_date)
    WHERE doctor_id IS NOT NULL;
