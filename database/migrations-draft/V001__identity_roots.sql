-- DRAFT ONLY: MySQL 8.x baseline, not wired to Flyway and not approved for execution.
-- Assumptions: InnoDB, utf8mb4_0900_ai_ci; Instants use TIMESTAMP(6);
-- LocalDateTime values use DATETIME(6); booleans use BIT(1).
-- No USE statement. FK deletes use MySQL's default RESTRICT behavior.

CREATE TABLE admin_accounts (
    id BIGINT NOT NULL AUTO_INCREMENT,
    email VARCHAR(160) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    enabled BIT(1) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_admin_accounts_email UNIQUE (email)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE doctors (
    id BIGINT NOT NULL AUTO_INCREMENT,
    full_name VARCHAR(120) NOT NULL,
    email VARCHAR(160) NOT NULL,
    mobile_number VARCHAR(10) NULL,
    qualification VARCHAR(120) NULL,
    specialization VARCHAR(120) NULL,
    medical_registration_number VARCHAR(100) NULL,
    password_hash VARCHAR(100) NOT NULL,
    enabled BIT(1) NOT NULL,
    approval_status VARCHAR(20) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_doctors_email UNIQUE (email)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE staff_accounts (
    id BIGINT NOT NULL AUTO_INCREMENT,
    email VARCHAR(160) NOT NULL,
    full_name VARCHAR(120) NOT NULL,
    mobile_number VARCHAR(10) NULL,
    password_hash VARCHAR(100) NOT NULL,
    enabled BIT(1) NOT NULL DEFAULT b'1',
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_staff_accounts_email UNIQUE (email)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
