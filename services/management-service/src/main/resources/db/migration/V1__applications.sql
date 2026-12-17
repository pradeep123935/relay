CREATE TABLE management.applications (
    id uuid PRIMARY KEY,
    name varchar(100) NOT NULL CHECK (btrim(name) <> ''),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE management.api_keys (
    key_hash char(64) PRIMARY KEY,
    application_id uuid NOT NULL REFERENCES management.applications(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    revoked_at timestamptz
);
CREATE INDEX api_keys_app ON management.api_keys(application_id);
