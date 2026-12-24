-- Members with all_entities = false see only the entities listed here.
CREATE TABLE member_entity_access (
    organization_id UUID NOT NULL,
    user_id         UUID NOT NULL,
    entity_id       UUID NOT NULL,
    expires_at      TIMESTAMPTZ,
    PRIMARY KEY (organization_id, user_id, entity_id),
    FOREIGN KEY (organization_id, user_id) REFERENCES member (organization_id, user_id) ON DELETE CASCADE,
    FOREIGN KEY (organization_id, entity_id) REFERENCES tracked_entity (organization_id, id) ON DELETE CASCADE
);
SELECT isolate_tenant('member_entity_access');
