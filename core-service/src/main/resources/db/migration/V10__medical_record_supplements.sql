ALTER TABLE medical_records ADD COLUMN supplemented_record_id uuid;
ALTER TABLE medical_records ADD CONSTRAINT medical_supplement_owned
    FOREIGN KEY (supplemented_record_id,patient_id) REFERENCES medical_records(id,patient_id);
ALTER TABLE medical_records ADD CONSTRAINT medical_supplement_patient_created
    CHECK (supplemented_record_id IS NULL OR (source_type='PATIENT_UPLOADED' AND supplemented_record_id<>id));
CREATE INDEX medical_supplements_record ON medical_records(supplemented_record_id,record_date DESC,id)
    WHERE supplemented_record_id IS NOT NULL;
