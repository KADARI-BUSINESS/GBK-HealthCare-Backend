-- DRAFT ONLY: current doctor queue lifecycle and consultation records.

CREATE TABLE doctor_queue_entries (
    id BIGINT NOT NULL AUTO_INCREMENT,
    nursing_queue_entry_id BIGINT NOT NULL,
    patient_visit_id BIGINT NOT NULL,
    assigned_doctor_id BIGINT NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'WAITING',
    created_at DATETIME(6) NOT NULL,
    claimed_at DATETIME(6) NULL,
    consultation_started_at DATETIME(6) NULL,
    held_at DATETIME(6) NULL,
    signed_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_doctor_queue_nursing_entry UNIQUE (nursing_queue_entry_id),
    CONSTRAINT uk_doctor_queue_visit UNIQUE (patient_visit_id),
    KEY idx_doctor_queue_doctor_status_created (assigned_doctor_id, status, created_at),
    CONSTRAINT fk_doctor_queue_nursing_entry
        FOREIGN KEY (nursing_queue_entry_id) REFERENCES nursing_queue_entries(id),
    CONSTRAINT fk_doctor_queue_visit
        FOREIGN KEY (patient_visit_id) REFERENCES patient_visits(id),
    CONSTRAINT fk_doctor_queue_doctor
        FOREIGN KEY (assigned_doctor_id) REFERENCES doctors(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE consultation_addenda (
    id BIGINT NOT NULL AUTO_INCREMENT,
    patient_visit_id BIGINT NOT NULL,
    doctor_id BIGINT NOT NULL,
    addendum_text TEXT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_consult_addenda_visit_created (patient_visit_id, created_at),
    CONSTRAINT fk_consult_addenda_visit
        FOREIGN KEY (patient_visit_id) REFERENCES patient_visits(id),
    CONSTRAINT fk_consult_addenda_doctor
        FOREIGN KEY (doctor_id) REFERENCES doctors(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE doctor_opd_audit_events (
    id BIGINT NOT NULL AUTO_INCREMENT,
    doctor_id BIGINT NOT NULL,
    patient_visit_id BIGINT NOT NULL,
    queue_entry_id BIGINT NOT NULL,
    action_type VARCHAR(32) NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_doctor_opd_audit_encounter_time (patient_visit_id, occurred_at),
    KEY idx_doctor_opd_audit_actor_time (doctor_id, occurred_at),
    CONSTRAINT fk_doctor_opd_audit_doctor
        FOREIGN KEY (doctor_id) REFERENCES doctors(id),
    CONSTRAINT fk_doctor_opd_audit_visit
        FOREIGN KEY (patient_visit_id) REFERENCES patient_visits(id),
    CONSTRAINT fk_doctor_opd_audit_queue
        FOREIGN KEY (queue_entry_id) REFERENCES doctor_queue_entries(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE clinical_order_audit_events (
    id BIGINT NOT NULL AUTO_INCREMENT,
    doctor_id BIGINT NOT NULL,
    patient_visit_id BIGINT NOT NULL,
    resource_type VARCHAR(24) NOT NULL,
    resource_id BIGINT NOT NULL,
    action_type VARCHAR(32) NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_clinical_order_audit_visit_time (patient_visit_id, occurred_at),
    CONSTRAINT fk_clinical_order_audit_doctor
        FOREIGN KEY (doctor_id) REFERENCES doctors(id),
    CONSTRAINT fk_clinical_order_audit_visit
        FOREIGN KEY (patient_visit_id) REFERENCES patient_visits(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE patient_history_access_events (
    id BIGINT NOT NULL AUTO_INCREMENT,
    doctor_id BIGINT NOT NULL,
    patient_id BIGINT NOT NULL,
    encounter_id BIGINT NOT NULL,
    accessed_resource VARCHAR(48) NOT NULL,
    accessed_resource_id BIGINT NULL,
    accessed_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_history_access_doctor_time (doctor_id, accessed_at),
    KEY idx_history_access_patient_time (patient_id, accessed_at),
    KEY idx_history_access_encounter (encounter_id, accessed_at),
    CONSTRAINT fk_history_access_doctor
        FOREIGN KEY (doctor_id) REFERENCES doctors(id),
    CONSTRAINT fk_history_access_patient
        FOREIGN KEY (patient_id) REFERENCES patients(id),
    CONSTRAINT fk_history_access_visit
        FOREIGN KEY (encounter_id) REFERENCES patient_visits(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
