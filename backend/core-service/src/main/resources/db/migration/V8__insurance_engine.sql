CREATE TABLE insurance_providers (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    provider_code varchar(32) NOT NULL UNIQUE,
    provider_name varchar(120) NOT NULL,
    description varchar(500) NOT NULL DEFAULT '',
    integration_type varchar(16) NOT NULL DEFAULT 'SIMULATED' CHECK (integration_type IN ('SIMULATED','EXTERNAL_API')),
    active boolean NOT NULL DEFAULT true CHECK (NOT active OR integration_type='SIMULATED'),
    simulation varchar(24) NOT NULL DEFAULT 'NORMAL' CHECK (simulation IN ('NORMAL','TIMEOUT','UNAVAILABLE','MALFORMED','RATE_LIMITED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE insurance_plans (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    provider_id uuid NOT NULL REFERENCES insurance_providers,
    plan_code varchar(32) NOT NULL,
    plan_name varchar(120) NOT NULL,
    description varchar(500) NOT NULL DEFAULT '',
    coverage_type varchar(32) NOT NULL,
    active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (provider_id,plan_code),
    UNIQUE (provider_id,id)
);

CREATE TABLE patient_insurance_policies (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    patient_id uuid NOT NULL REFERENCES patient_profiles(user_id),
    provider_id uuid NOT NULL REFERENCES insurance_providers,
    plan_id uuid NOT NULL,
    protected_policy_number varchar(64) NOT NULL,
    masked_policy_number varchar(32) NOT NULL,
    simulation varchar(24) NOT NULL CHECK (simulation IN ('NORMAL','INVALID','EXPIRED','TIMEOUT','UNAVAILABLE','MALFORMED','RATE_LIMITED')),
    policyholder_name varchar(120) NOT NULL,
    relationship_to_policyholder varchar(16) NOT NULL CHECK (relationship_to_policyholder IN ('SELF','SPOUSE','CHILD','PARENT','OTHER')),
    valid_from date NOT NULL,
    valid_until date NOT NULL CHECK (valid_until>=valid_from),
    policy_status varchar(24) NOT NULL DEFAULT 'PENDING_VERIFICATION'
        CHECK (policy_status IN ('ACTIVE','EXPIRED','INACTIVE','PENDING_VERIFICATION','INVALID')),
    primary_policy boolean NOT NULL DEFAULT false CHECK (NOT primary_policy OR policy_status<>'INACTIVE'),
    revision bigint NOT NULL DEFAULT 1,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (provider_id,plan_id) REFERENCES insurance_plans(provider_id,id),
    UNIQUE (patient_id,provider_id,protected_policy_number),
    UNIQUE (patient_id,id,provider_id)
);
CREATE UNIQUE INDEX insurance_one_primary ON patient_insurance_policies(patient_id) WHERE primary_policy;

CREATE TABLE insurance_hospital_networks (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    provider_id uuid NOT NULL REFERENCES insurance_providers,
    plan_id uuid,
    hospital_id uuid NOT NULL REFERENCES hospitals,
    provider_hospital_reference varchar(80) NOT NULL,
    network_status varchar(16) NOT NULL CHECK (network_status IN ('IN_NETWORK','OUT_OF_NETWORK')),
    effective_from date NOT NULL,
    effective_until date CHECK (effective_until>=effective_from),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (provider_id,plan_id) REFERENCES insurance_plans(provider_id,id),
    UNIQUE NULLS NOT DISTINCT (provider_id,plan_id,hospital_id,effective_from)
);

CREATE TABLE insurance_coverage_rules (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    plan_id uuid NOT NULL REFERENCES insurance_plans,
    service_type varchar(16) NOT NULL CHECK (service_type='CONSULTATION'),
    specialization_id uuid REFERENCES specializations,
    consultation_mode varchar(16) NOT NULL CHECK (consultation_mode IN ('IN_PERSON','VIDEO','BOTH')),
    coverage_percentage numeric(5,2) NOT NULL CHECK (coverage_percentage BETWEEN 0 AND 100),
    deductible_amount numeric(12,2) NOT NULL CHECK (deductible_amount>=0),
    copayment_percentage numeric(5,2) NOT NULL CHECK (copayment_percentage BETWEEN 0 AND 100),
    maximum_coverage_amount numeric(12,2) NOT NULL CHECK (maximum_coverage_amount>=0),
    remaining_benefit numeric(12,2) NOT NULL CHECK (remaining_benefit>=0),
    preauthorization_required boolean NOT NULL,
    effective_from date NOT NULL,
    effective_until date CHECK (effective_until>=effective_from),
    active boolean NOT NULL DEFAULT true,
    UNIQUE NULLS NOT DISTINCT (plan_id,service_type,specialization_id,consultation_mode,effective_from)
);

CREATE TABLE insurance_configuration_revision (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    revision bigint NOT NULL DEFAULT 1
);
INSERT INTO insurance_configuration_revision DEFAULT VALUES;

CREATE TABLE insurance_eligibility_checks (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    patient_id uuid NOT NULL,
    policy_id uuid NOT NULL,
    provider_id uuid NOT NULL,
    doctor_id uuid REFERENCES doctor_profiles(user_id),
    hospital_id uuid NOT NULL REFERENCES hospitals,
    affiliation_id uuid REFERENCES doctor_hospital_affiliations,
    appointment_id uuid REFERENCES appointments,
    service_type varchar(16) NOT NULL CHECK (service_type IN ('CONSULTATION','HOSPITAL')),
    consultation_mode varchar(16) CHECK (consultation_mode IN ('IN_PERSON','VIDEO')),
    consultation_fee_snapshot numeric(12,2) CHECK (consultation_fee_snapshot>=0),
    eligibility_status varchar(24) NOT NULL CHECK (eligibility_status IN ('ELIGIBLE','INELIGIBLE','PARTIALLY_COVERED','PRE_AUTH_REQUIRED','PENDING','UNKNOWN')),
    network_status varchar(16) NOT NULL CHECK (network_status IN ('IN_NETWORK','OUT_OF_NETWORK','UNKNOWN')),
    policy_verification_status varchar(16) NOT NULL CHECK (policy_verification_status IN ('VALID','EXPIRED','INVALID','UNKNOWN')),
    preauthorization_status varchar(16) NOT NULL CHECK (preauthorization_status IN ('NOT_REQUIRED','REQUIRED','REQUESTED','APPROVED','REJECTED','EXPIRED','UNKNOWN')),
    estimated_covered_amount numeric(12,2),
    estimated_patient_amount numeric(12,2),
    currency char(3) NOT NULL CHECK (currency='INR'),
    provider_reference varchar(80),
    checked_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL CHECK (expires_at>checked_at),
    failure_code varchar(32),
    sanitized_result_details jsonb NOT NULL,
    policy_revision bigint NOT NULL,
    configuration_revision bigint NOT NULL,
    FOREIGN KEY (patient_id,policy_id,provider_id) REFERENCES patient_insurance_policies(patient_id,id,provider_id),
    UNIQUE (id,policy_id),
    UNIQUE (id,patient_id,policy_id),
    CHECK ((service_type='CONSULTATION' AND affiliation_id IS NOT NULL AND doctor_id IS NOT NULL
            AND consultation_mode IS NOT NULL AND consultation_fee_snapshot IS NOT NULL)
        OR (service_type='HOSPITAL' AND affiliation_id IS NULL AND doctor_id IS NULL
            AND consultation_mode IS NULL AND consultation_fee_snapshot IS NULL)),
    CHECK ((estimated_covered_amount IS NULL AND estimated_patient_amount IS NULL)
        OR (consultation_fee_snapshot IS NOT NULL AND estimated_covered_amount IS NOT NULL
            AND estimated_patient_amount IS NOT NULL AND estimated_covered_amount>=0 AND estimated_patient_amount>=0
            AND estimated_covered_amount+estimated_patient_amount=consultation_fee_snapshot))
);
CREATE INDEX insurance_history ON insurance_eligibility_checks(patient_id,checked_at DESC,id DESC);
CREATE INDEX insurance_snapshot_lookup ON insurance_eligibility_checks(policy_id,hospital_id,affiliation_id,checked_at DESC);
CREATE INDEX insurance_provider_statistics ON insurance_eligibility_checks(provider_id,checked_at DESC);

CREATE TABLE appointment_insurance_details (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    appointment_id uuid NOT NULL UNIQUE REFERENCES appointments,
    policy_id uuid NOT NULL,
    eligibility_check_id uuid NOT NULL REFERENCES insurance_eligibility_checks,
    eligibility_status_snapshot varchar(24) NOT NULL,
    estimated_covered_amount numeric(12,2) NOT NULL CHECK (estimated_covered_amount>=0),
    estimated_patient_amount numeric(12,2) NOT NULL CHECK (estimated_patient_amount>=0),
    currency char(3) NOT NULL CHECK (currency='INR'),
    preauthorization_status varchar(16) NOT NULL CHECK (preauthorization_status IN ('NOT_REQUIRED','APPROVED')),
    invalidated_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (eligibility_check_id,policy_id) REFERENCES insurance_eligibility_checks(id,policy_id)
);

CREATE TABLE insurance_preauthorization_requests (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    patient_id uuid NOT NULL,
    policy_id uuid NOT NULL,
    eligibility_check_id uuid NOT NULL,
    appointment_id uuid REFERENCES appointments,
    provider_reference varchar(80) NOT NULL UNIQUE,
    request_key varchar(128) NOT NULL,
    request_status varchar(16) NOT NULL CHECK (request_status IN ('REQUESTED','APPROVED','REJECTED','EXPIRED')),
    requested_at timestamptz NOT NULL,
    resolved_at timestamptz,
    expires_at timestamptz NOT NULL CHECK (expires_at>requested_at),
    simulated_outcome varchar(16) NOT NULL CHECK (simulated_outcome IN ('APPROVED','REJECTED','EXPIRED')),
    sanitized_response_details jsonb NOT NULL DEFAULT '{}',
    UNIQUE (patient_id,request_key),
    UNIQUE (eligibility_check_id),
    FOREIGN KEY (eligibility_check_id,patient_id,policy_id) REFERENCES insurance_eligibility_checks(id,patient_id,policy_id)
);
CREATE INDEX insurance_preauthorization_history ON insurance_preauthorization_requests(patient_id,requested_at DESC,id DESC);
