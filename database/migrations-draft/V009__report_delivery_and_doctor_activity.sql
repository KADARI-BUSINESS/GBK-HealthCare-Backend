-- DRAFT ONLY: report delivery records and doctor activity history.

CREATE TABLE patient_report_deliveries (
    id BIGINT NOT NULL AUTO_INCREMENT,
    patient_id BIGINT NOT NULL,
    visit_id BIGINT NOT NULL,
    recipient_email VARCHAR(160) NOT NULL,
    consent_given BIT(1) NOT NULL,
    consented_at DATETIME(6) NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    attempt_count INT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    last_attempt_at DATETIME(6) NULL,
    sent_at DATETIME(6) NULL,
    failure_code VARCHAR(100) NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_report_delivery_patient
        FOREIGN KEY (patient_id) REFERENCES patients(id),
    CONSTRAINT fk_report_delivery_visit
        FOREIGN KEY (visit_id) REFERENCES patient_visits(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE doctor_activity (
    id BIGINT NOT NULL AUTO_INCREMENT,
    doctor_id BIGINT NOT NULL,
    action_type VARCHAR(40) NOT NULL,
    entity_type VARCHAR(20) NOT NULL,
    entity_id BIGINT NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_doctor_activity_doctor_time_id (doctor_id, occurred_at, id),
    CONSTRAINT fk_doctor_activity_doctor
        FOREIGN KEY (doctor_id) REFERENCES doctors(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
