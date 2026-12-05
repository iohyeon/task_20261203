CREATE TABLE members (
    id VARCHAR(64) PRIMARY KEY,
    name VARCHAR(200) NOT NULL,
    email VARCHAR(320) NOT NULL,
    address VARCHAR(500) NOT NULL,
    registered_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_members_name_id ON members (name, id);
