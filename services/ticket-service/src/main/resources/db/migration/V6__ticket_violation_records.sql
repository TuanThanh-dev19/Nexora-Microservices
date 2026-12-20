-- Preserve review and appeal records even though their public APIs remain out of scope.
CREATE TABLE dbo.violation_cases (
    id BIGINT IDENTITY(1,1) NOT NULL,
    ticket_id BIGINT NOT NULL,
    subject_user_id BIGINT NOT NULL,
    opened_by BIGINT NOT NULL,
    review_status VARCHAR(30) NOT NULL CONSTRAINT df_violation_cases_status DEFAULT 'OPEN',
    allegation_reason NVARCHAR(2000) NOT NULL,
    decision_reason NVARCHAR(2000) NULL,
    reviewed_by BIGINT NULL,
    restriction_until DATETIMEOFFSET(7) NULL,
    opened_at DATETIMEOFFSET(7) NOT NULL CONSTRAINT df_violation_cases_opened_at DEFAULT SYSUTCDATETIME(),
    reviewed_at DATETIMEOFFSET(7) NULL,
    CONSTRAINT pk_violation_cases PRIMARY KEY (id),
    CONSTRAINT uq_violation_cases_ticket UNIQUE (ticket_id),
    CONSTRAINT fk_violation_cases_ticket FOREIGN KEY (ticket_id) REFERENCES dbo.tickets(id),
    CONSTRAINT ck_violation_cases_status CHECK (review_status IN
        ('OPEN', 'UNDER_REVIEW', 'CONFIRMED', 'DISMISSED', 'RESTRICTED')),
    CONSTRAINT ck_violation_cases_review_metadata CHECK (
        (review_status IN ('OPEN', 'UNDER_REVIEW') AND reviewed_at IS NULL)
        OR (review_status IN ('CONFIRMED', 'DISMISSED', 'RESTRICTED')
            AND reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL
            AND decision_reason IS NOT NULL))
);
CREATE INDEX idx_violation_cases_subject_status ON dbo.violation_cases
    (subject_user_id, review_status, opened_at DESC);

CREATE TABLE dbo.violation_appeals (
    id BIGINT IDENTITY(1,1) NOT NULL,
    violation_case_id BIGINT NOT NULL,
    submitted_by BIGINT NOT NULL,
    appeal_text NVARCHAR(2000) NOT NULL,
    appeal_status VARCHAR(30) NOT NULL CONSTRAINT df_violation_appeals_status DEFAULT 'SUBMITTED',
    reviewed_by BIGINT NULL,
    decision_note NVARCHAR(2000) NULL,
    submitted_at DATETIMEOFFSET(7) NOT NULL CONSTRAINT df_violation_appeals_submitted_at DEFAULT SYSUTCDATETIME(),
    reviewed_at DATETIMEOFFSET(7) NULL,
    CONSTRAINT pk_violation_appeals PRIMARY KEY (id),
    CONSTRAINT fk_violation_appeals_case FOREIGN KEY (violation_case_id) REFERENCES dbo.violation_cases(id),
    CONSTRAINT ck_violation_appeals_status CHECK (appeal_status IN
        ('SUBMITTED', 'UNDER_REVIEW', 'APPROVED', 'REJECTED', 'WITHDRAWN')),
    CONSTRAINT ck_violation_appeals_review_metadata CHECK (
        (appeal_status IN ('SUBMITTED', 'UNDER_REVIEW', 'WITHDRAWN') AND reviewed_at IS NULL)
        OR (appeal_status IN ('APPROVED', 'REJECTED')
            AND reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL
            AND decision_note IS NOT NULL))
);
CREATE INDEX idx_violation_appeals_case_time ON dbo.violation_appeals
    (violation_case_id, submitted_at DESC);
