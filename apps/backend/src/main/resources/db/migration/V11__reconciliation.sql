-- When reading a provider's own copy of the positions last succeeded. Belongs to no organization.
CREATE TABLE reconciliation (
    provider     VARCHAR(20) PRIMARY KEY,
    succeeded_at TIMESTAMPTZ NOT NULL
);
