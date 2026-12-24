-- null follows the role: on for administrators and managers, off for operators.
ALTER TABLE member ADD COLUMN alert_emails BOOLEAN;

-- When the emails about an alert should next be tried; null once there is nothing left to send.
ALTER TABLE alert ADD COLUMN email_due_at TIMESTAMPTZ,
    ADD COLUMN created_at TIMESTAMPTZ NOT NULL DEFAULT now();
ALTER TABLE alert ALTER COLUMN created_at DROP DEFAULT;
CREATE INDEX idx_alert_email_due ON alert (organization_id, email_due_at) WHERE email_due_at IS NOT NULL;

-- Who has been sent an email about an alert, so that nobody gets it twice.
CREATE TABLE alert_email (
    organization_id UUID NOT NULL,
    alert_id        UUID NOT NULL,
    user_id         UUID NOT NULL,
    sent_at         TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (alert_id, user_id),
    FOREIGN KEY (organization_id, alert_id) REFERENCES alert (organization_id, id) ON DELETE CASCADE
);
SELECT isolate_tenant('alert_email');
