-- DRAFT ONLY: complete current patient/visit/follow-up model.
-- patient ownership (doctor_account_id) remains independent of visit assignment.

CREATE TABLE patients (
    id BIGINT NOT NULL AUTO_INCREMENT,
    full_name VARCHAR(120) NOT NULL,
    age INT NOT NULL,
    gender VARCHAR(10) NOT NULL,
    visit_date DATE NOT NULL,
    phone VARCHAR(10) NOT NULL,
    email VARCHAR(160) NULL,
    temperature DOUBLE NULL,
    pulse_rate INT NULL,
    spo2 INT NULL,
    bp_systolic INT NULL,
    bp_diastolic INT NULL,
    chief_complaints TEXT NULL,
    present_illness TEXT NULL,
    general_examination TEXT NULL,
    heart_examination TEXT NULL,
    lungs_examination TEXT NULL,
    abdomen_examination TEXT NULL,
    rectal_examination TEXT NULL,
    doctor VARCHAR(100) NOT NULL,
    doctor_account_id BIGINT NULL,
    PRIMARY KEY (id),
    KEY idx_patients_doctor_account (doctor_account_id),
    CONSTRAINT fk_patients_doctor_account
        FOREIGN KEY (doctor_account_id) REFERENCES doctors(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE patient_visits (
    id BIGINT NOT NULL AUTO_INCREMENT,
    patient_id BIGINT NOT NULL,
    visit_date DATE NULL,
    follow_up_date DATE NULL,
    follow_up_notes TEXT NULL,
    chief_complaints VARCHAR(1000) NULL,
    present_illness TEXT NULL,
    general_examination TEXT NULL,
    heart_examination TEXT NULL,
    lungs_examination TEXT NULL,
    abdomen_examination TEXT NULL,
    rectal_examination TEXT NULL,
    temperature DOUBLE NULL,
    pulse_rate INT NULL,
    spo2 INT NULL,
    bp_systolic INT NULL,
    bp_diastolic INT NULL,
    doctor VARCHAR(100) NULL,
    diagnosis TEXT NULL,
    treatment_plan TEXT NULL,
    created_at DATETIME(6) NOT NULL,
    visit_number INT NULL,
    encounter_type VARCHAR(20) NULL,
    assigned_doctor_id BIGINT NULL,
    checked_in_by_staff_id BIGINT NULL,
    emergency_priority BIT(1) NOT NULL DEFAULT b'0',
    emergency_note TEXT NULL,
    source_follow_up_id BIGINT NULL,
    check_in_request_key VARCHAR(36) NULL,
    encounter_status VARCHAR(32) NULL,
    consultation_status VARCHAR(16) NULL,
    assessment TEXT NULL,
    doctor_notes TEXT NULL,
    consultation_signed_at DATETIME(6) NULL,
    checkout_status VARCHAR(24) NULL,
    checkout_completed_at DATETIME(6) NULL,
    checkout_completed_by_staff_id BIGINT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_patient_visits_follow_up (source_follow_up_id),
    UNIQUE KEY uk_patient_visits_check_in_key (check_in_request_key),
    KEY idx_patient_visits_assigned_doctor_date (assigned_doctor_id, visit_date),
    KEY idx_patient_visits_checkout_complete (checkout_status, checkout_completed_at),
    KEY idx_patient_visits_patient (patient_id),
    CONSTRAINT fk_patient_visits_patient
        FOREIGN KEY (patient_id) REFERENCES patients(id),
    CONSTRAINT fk_patient_visits_assigned_doctor
        FOREIGN KEY (assigned_doctor_id) REFERENCES doctors(id),
    CONSTRAINT fk_patient_visits_checked_in_staff
        FOREIGN KEY (checked_in_by_staff_id) REFERENCES staff_accounts(id),
    CONSTRAINT fk_patient_visits_checkout_staff
        FOREIGN KEY (checkout_completed_by_staff_id) REFERENCES staff_accounts(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE patient_follow_ups (
    id BIGINT NOT NULL AUTO_INCREMENT,
    visit_id BIGINT NOT NULL,
    follow_up_date DATE NOT NULL,
    follow_up_notes TEXT NULL,
    status VARCHAR(20) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    completed_at DATETIME(6) NULL,
    checked_in_at DATETIME(6) NULL,
    started_at DATETIME(6) NULL,
    cancelled_at DATETIME(6) NULL,
    cancelled_by_actor_type VARCHAR(16) NULL,
    cancelled_by_actor_id BIGINT NULL,
    cancellation_reason VARCHAR(1000) NULL,
    missed_at DATETIME(6) NULL,
    missed_by_actor_type VARCHAR(16) NULL,
    missed_by_actor_id BIGINT NULL,
    missed_reason VARCHAR(1000) NULL,
    PRIMARY KEY (id),
    KEY idx_patient_follow_ups_status_date (status, follow_up_date),
    KEY idx_patient_follow_ups_visit (visit_id),
    CONSTRAINT fk_patient_follow_ups_visit
        FOREIGN KEY (visit_id) REFERENCES patient_visits(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

ALTER TABLE patient_visits
    ADD CONSTRAINT fk_patient_visits_source_follow_up
        FOREIGN KEY (source_follow_up_id) REFERENCES patient_follow_ups(id);
