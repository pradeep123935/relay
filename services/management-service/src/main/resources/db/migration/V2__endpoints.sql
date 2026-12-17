CREATE TABLE management.event_types (
    application_id uuid NOT NULL REFERENCES management.applications(id),
    name varchar(100) NOT NULL CHECK (name ~ '^[a-z][a-z0-9_]*([.][a-z][a-z0-9_]*)+$'),
    PRIMARY KEY (application_id, name)
);

CREATE TABLE management.endpoints (
    application_id uuid NOT NULL REFERENCES management.applications(id),
    id uuid NOT NULL,
    url varchar(2048) NOT NULL,
    enabled boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (application_id, id),
    UNIQUE (application_id, url)
);

CREATE TABLE management.subscriptions (
    application_id uuid NOT NULL,
    endpoint_id uuid NOT NULL,
    event_type varchar(100) NOT NULL,
    PRIMARY KEY (application_id, endpoint_id, event_type),
    FOREIGN KEY (application_id, endpoint_id)
        REFERENCES management.endpoints(application_id, id) ON DELETE CASCADE,
    FOREIGN KEY (application_id, event_type)
        REFERENCES management.event_types(application_id, name)
);
CREATE INDEX subscriptions_by_event
    ON management.subscriptions(application_id, event_type, endpoint_id);
