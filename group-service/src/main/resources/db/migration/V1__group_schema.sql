CREATE TABLE member_groups (
    id VARCHAR(64) PRIMARY KEY,
    name VARCHAR(200) NOT NULL,
    pricing VARCHAR(8) NOT NULL,
    CONSTRAINT ck_member_groups_pricing CHECK (pricing IN ('Free', 'Advanced', 'Premium'))
);

CREATE TABLE group_memberships (
    member_id VARCHAR(64) PRIMARY KEY,
    group_id VARCHAR(64) NOT NULL,
    permission VARCHAR(6) NOT NULL,
    joined_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_group_memberships_permission CHECK (permission IN ('Viewer', 'Editor', 'Admin'))
);

CREATE INDEX idx_group_memberships_group_id ON group_memberships (group_id);

ALTER TABLE group_memberships ADD CONSTRAINT fk_group_memberships_group
    FOREIGN KEY (group_id) REFERENCES member_groups (id);
