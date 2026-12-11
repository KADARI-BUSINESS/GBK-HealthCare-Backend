-- DRAFT ONLY: includes current claim/release lifecycle fields.

CREATE TABLE nursing_queue_entries (
    id BIGINT NOT NULL AUTO_INCREMENT,
    patient_visit_id BIGINT NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'WAITING',
    created_at DATETIME(6) NOT NULL,
    claimed_by_staff_id BIGINT NULL,
    claimed_at DATETIME(6) NULL,
    handed_off_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_nursing_queue_patient_visit UNIQUE (patient_visit_id),
    KEY idx_nursing_queue_status_created (status, created_at),
    KEY idx_nursing_queue_claimed_staff (claimed_by_staff_id, status),
    CONSTRAINT fk_nursing_queue_patient_visit
        FOREIGN KEY (patient_visit_id) REFERENCES patient_visits(id),
    CONSTRAINT fk_nursing_queue_claimed_staff
        FOREIGN KEY (claimed_by_staff_id) REFERENCES staff_accounts(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
