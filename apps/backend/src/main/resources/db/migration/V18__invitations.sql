-- Someone who has been invited has a row here with an identifier of its own as user_id, which gives nobody access. It
-- becomes the person's when they accept. Until then these columns hold what the administrator typed, and whom it is for.
ALTER TABLE member
    ADD COLUMN invited_person_id UUID,
    ADD COLUMN invited_email     TEXT,
    ADD COLUMN invited_name      TEXT,
    ADD COLUMN invited_until     TIMESTAMPTZ,
    -- Only in the email that sets the password of an account made for this invitation. Whoever has it has answered.
    ADD COLUMN invitation_key    TEXT,
    ADD CHECK (num_nulls(invited_person_id, invited_email, invited_name, invited_until) IN (0, 4)),
    ADD UNIQUE (organization_id, invited_person_id);

-- The entities chosen before acceptance stay with the member.
ALTER TABLE member_entity_access
    DROP CONSTRAINT member_entity_access_organization_id_user_id_fkey,
    ADD FOREIGN KEY (organization_id, user_id) REFERENCES member (organization_id, user_id) ON UPDATE CASCADE ON DELETE CASCADE;
