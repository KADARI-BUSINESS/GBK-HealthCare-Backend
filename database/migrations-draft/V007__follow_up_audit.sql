-- DRAFT ONLY: follow-up audit records retain polymorphic actor IDs without actor FKs.

CREATE TABLE patient_follow_up_audit_events (
    id BIGINT NOT NULL AUTO_INCREMENT,
    follow_up_id BIGINT NOT NULL,
    previous_status VARCHAR(20) NULL,
    new_status VARCHAR(20) NOT NULL,
    action_type VARCHAR(32) NOT NULL,
    actor_type VARCHAR(16) NOT NULL,
    actor_id BIGINT NOT NULL,
    reason VARCHAR(1000) NULL,
    encounter_id BIGINT NULL,
    occurred_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_follow_up_audit_follow_up_time (follow_up_id, occurred_at),
    KEY idx_follow_up_audit_actor_time (actor_type, actor_id, occurred_at),
    CONSTRAINT fk_follow_up_audit_follow_up
        FOREIGN KEY (follow_up_id) REFERENCES patient_follow_ups(id),
    CONSTRAINT fk_follow_up_audit_visit
        FOREIGN KEY (encounter_id) REFERENCES patient_visits(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
