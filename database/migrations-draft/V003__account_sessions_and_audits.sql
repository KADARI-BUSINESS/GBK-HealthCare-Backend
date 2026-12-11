-- DRAFT ONLY: account/session/audit tables depending on identity roots.

CREATE TABLE admin_refresh_sessions (
    id BIGINT NOT NULL AUTO_INCREMENT,
    admin_id BIGINT NOT NULL,
    family_id VARCHAR(36) NOT NULL,
    token_hash VARCHAR(64) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    expires_at TIMESTAMP(6) NOT NULL,
    revoked_at TIMESTAMP(6) NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_admin_refresh_token_hash UNIQUE (token_hash),
    KEY idx_admin_refresh_admin_id (admin_id),
    KEY idx_admin_refresh_family (family_id),
    CONSTRAINT fk_admin_refresh_admin
        FOREIGN KEY (admin_id) REFERENCES admin_accounts(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE doctor_refresh_sessions (
    id BIGINT NOT NULL AUTO_INCREMENT,
    doctor_id BIGINT NOT NULL,
    family_id VARCHAR(36) NOT NULL,
    token_hash VARCHAR(64) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    expires_at TIMESTAMP(6) NOT NULL,
    revoked_at TIMESTAMP(6) NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_doctor_refresh_token_hash UNIQUE (token_hash),
    KEY idx_doctor_refresh_doctor_id (doctor_id),
    KEY idx_doctor_refresh_family (family_id),
    CONSTRAINT fk_doctor_refresh_doctor
        FOREIGN KEY (doctor_id) REFERENCES doctors(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE doctor_approval_history (
    id BIGINT NOT NULL AUTO_INCREMENT,
    doctor_id BIGINT NOT NULL,
    previous_approval_status VARCHAR(20) NOT NULL,
    new_approval_status VARCHAR(20) NOT NULL,
    admin_id BIGINT NOT NULL,
    admin_email VARCHAR(160) NOT NULL,
    decision_at DATETIME(6) NOT NULL,
    rejection_reason VARCHAR(500) NULL,
    PRIMARY KEY (id),
    KEY idx_doctor_approval_history_decision (decision_at, id),
    KEY idx_doctor_approval_history_doctor (doctor_id, decision_at, id),
    CONSTRAINT fk_doctor_approval_history_doctor
        FOREIGN KEY (doctor_id) REFERENCES doctors(id),
    CONSTRAINT fk_doctor_approval_history_admin
        FOREIGN KEY (admin_id) REFERENCES admin_accounts(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE staff_role_assignments (
    id BIGINT NOT NULL AUTO_INCREMENT,
    staff_id BIGINT NOT NULL,
    role_code VARCHAR(24) NOT NULL,
    active BIT(1) NOT NULL DEFAULT b'1',
    assigned_by_admin_id BIGINT NOT NULL,
    assigned_at TIMESTAMP(6) NOT NULL,
    revoked_at TIMESTAMP(6) NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_staff_role UNIQUE (staff_id, role_code),
    KEY idx_staff_role_active (role_code, active, staff_id),
    CONSTRAINT fk_staff_role_account
        FOREIGN KEY (staff_id) REFERENCES staff_accounts(id),
    CONSTRAINT fk_staff_role_admin
        FOREIGN KEY (assigned_by_admin_id) REFERENCES admin_accounts(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE staff_refresh_sessions (
    id BIGINT NOT NULL AUTO_INCREMENT,
    staff_id BIGINT NOT NULL,
    family_id VARCHAR(36) NOT NULL,
    token_hash VARCHAR(64) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    expires_at TIMESTAMP(6) NOT NULL,
    revoked_at TIMESTAMP(6) NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_staff_refresh_token_hash UNIQUE (token_hash),
    KEY idx_staff_refresh_account (staff_id),
    KEY idx_staff_refresh_family (family_id),
    CONSTRAINT fk_staff_refresh_account
        FOREIGN KEY (staff_id) REFERENCES staff_accounts(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE staff_account_audit_events (
    id BIGINT NOT NULL AUTO_INCREMENT,
    actor_admin_id BIGINT NOT NULL,
    actor_admin_email VARCHAR(160) NOT NULL,
    actor_role VARCHAR(24) NOT NULL,
    target_staff_id BIGINT NOT NULL,
    action_type VARCHAR(32) NOT NULL,
    detail VARCHAR(300) NOT NULL,
    occurred_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_staff_audit_target_time (target_staff_id, occurred_at, id),
    KEY idx_staff_audit_actor_time (actor_admin_id, occurred_at, id),
    CONSTRAINT fk_staff_audit_admin
        FOREIGN KEY (actor_admin_id) REFERENCES admin_accounts(id),
    CONSTRAINT fk_staff_audit_target
        FOREIGN KEY (target_staff_id) REFERENCES staff_accounts(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
