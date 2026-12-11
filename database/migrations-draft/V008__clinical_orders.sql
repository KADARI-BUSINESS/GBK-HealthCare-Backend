-- DRAFT ONLY: prescription, investigation, and referral tables.

CREATE TABLE prescriptions (
    id BIGINT NOT NULL AUTO_INCREMENT,
    patient_visit_id BIGINT NOT NULL,
    doctor_id BIGINT NOT NULL,
    revision INT NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
    supersedes_prescription_id BIGINT NULL,
    notes TEXT NULL,
    created_at DATETIME(6) NOT NULL,
    signed_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_prescription_visit_revision UNIQUE (patient_visit_id, revision),
    KEY idx_prescription_visit_status (patient_visit_id, status),
    CONSTRAINT fk_prescription_visit
        FOREIGN KEY (patient_visit_id) REFERENCES patient_visits(id),
    CONSTRAINT fk_prescription_doctor
        FOREIGN KEY (doctor_id) REFERENCES doctors(id),
    CONSTRAINT fk_prescription_supersedes
        FOREIGN KEY (supersedes_prescription_id) REFERENCES prescriptions(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE prescription_items (
    id BIGINT NOT NULL AUTO_INCREMENT,
    prescription_id BIGINT NOT NULL,
    item_order INT NOT NULL,
    medicine_name VARCHAR(180) NOT NULL,
    dosage VARCHAR(120) NOT NULL,
    route VARCHAR(80) NOT NULL,
    frequency VARCHAR(120) NOT NULL,
    duration VARCHAR(80) NOT NULL,
    quantity DECIMAL(7,2) NOT NULL,
    instructions TEXT NULL,
    start_date DATE NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_prescription_item_order UNIQUE (prescription_id, item_order),
    CONSTRAINT fk_prescription_item_parent
        FOREIGN KEY (prescription_id) REFERENCES prescriptions(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE investigation_orders (
    id BIGINT NOT NULL AUTO_INCREMENT,
    patient_visit_id BIGINT NOT NULL,
    doctor_id BIGINT NOT NULL,
    type VARCHAR(16) NOT NULL,
    name VARCHAR(180) NOT NULL,
    indication TEXT NULL,
    priority VARCHAR(16) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ORDERED',
    ordered_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_investigation_visit_status (patient_visit_id, status),
    KEY idx_investigation_doctor_time (doctor_id, ordered_at),
    CONSTRAINT fk_investigation_visit
        FOREIGN KEY (patient_visit_id) REFERENCES patient_visits(id),
    CONSTRAINT fk_investigation_doctor
        FOREIGN KEY (doctor_id) REFERENCES doctors(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE referral_orders (
    id BIGINT NOT NULL AUTO_INCREMENT,
    patient_visit_id BIGINT NOT NULL,
    doctor_id BIGINT NOT NULL,
    specialty VARCHAR(160) NOT NULL,
    provider_or_facility VARCHAR(200) NULL,
    clinical_reason TEXT NOT NULL,
    priority VARCHAR(16) NOT NULL,
    instructions TEXT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'CREATED',
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_referral_visit_status (patient_visit_id, status),
    KEY idx_referral_doctor_time (doctor_id, created_at),
    CONSTRAINT fk_referral_visit
        FOREIGN KEY (patient_visit_id) REFERENCES patient_visits(id),
    CONSTRAINT fk_referral_doctor
        FOREIGN KEY (doctor_id) REFERENCES doctors(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
