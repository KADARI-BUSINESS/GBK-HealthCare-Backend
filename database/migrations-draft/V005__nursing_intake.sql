-- DRAFT ONLY: nursing intake snapshots and their append-only audit events.

CREATE TABLE nursing_intake_records (
    id BIGINT NOT NULL AUTO_INCREMENT,
    queue_entry_id BIGINT NOT NULL,
    nurse_staff_id BIGINT NOT NULL,
    revision INT NOT NULL,
    bp_systolic INT NULL,
    bp_diastolic INT NULL,
    pulse_rate INT NULL,
    temperature_c DECIMAL(5,2) NULL,
    respiratory_rate INT NULL,
    oxygen_saturation INT NULL,
    height_cm DECIMAL(6,2) NULL,
    weight_kg DECIMAL(6,2) NULL,
    bmi DECIMAL(7,2) NULL,
    allergies TEXT NULL,
    medication_reconciliation TEXT NULL,
    nursing_notes TEXT NULL,
    record_state VARCHAR(20) NOT NULL,
    recorded_at DATETIME(6) NOT NULL,
    signed_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_nursing_intake_queue_revision UNIQUE (queue_entry_id, revision),
    KEY idx_nursing_intake_queue_recorded (queue_entry_id, recorded_at),
    CONSTRAINT fk_nursing_intake_queue
        FOREIGN KEY (queue_entry_id) REFERENCES nursing_queue_entries(id),
    CONSTRAINT fk_nursing_intake_nurse
        FOREIGN KEY (nurse_staff_id) REFERENCES staff_accounts(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE nursing_intake_audit_events (
    id BIGINT NOT NULL AUTO_INCREMENT,
    queue_entry_id BIGINT NOT NULL,
    intake_record_id BIGINT NULL,
    actor_staff_id BIGINT NOT NULL,
    actor_role VARCHAR(16) NOT NULL DEFAULT 'NURSE',
    action_type VARCHAR(24) NOT NULL,
    revision INT NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_nursing_audit_queue_time (queue_entry_id, occurred_at, id),
    KEY idx_nursing_audit_actor_time (actor_staff_id, occurred_at, id),
    CONSTRAINT fk_nursing_audit_queue
        FOREIGN KEY (queue_entry_id) REFERENCES nursing_queue_entries(id),
    CONSTRAINT fk_nursing_audit_intake
        FOREIGN KEY (intake_record_id) REFERENCES nursing_intake_records(id),
    CONSTRAINT fk_nursing_audit_staff
        FOREIGN KEY (actor_staff_id) REFERENCES staff_accounts(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
