ALTER TABLE management.endpoints ADD COLUMN signing_secret text NOT NULL
    DEFAULT replace(gen_random_uuid()::text || gen_random_uuid()::text, '-', '');

CREATE TABLE management.events (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    application_id uuid NOT NULL,
    event_type varchar(100) NOT NULL,
    request_key varchar(128) NOT NULL,
    data jsonb NOT NULL CHECK (jsonb_typeof(data) = 'object'),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(application_id, request_key),
    UNIQUE(application_id, id),
    FOREIGN KEY (application_id, event_type) REFERENCES management.event_types(application_id, name)
);

CREATE SCHEMA delivery;
CREATE TABLE delivery.jobs (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    application_id uuid NOT NULL,
    event_id uuid NOT NULL,
    endpoint_id uuid NOT NULL,
    url text NOT NULL,
    status text NOT NULL DEFAULT 'QUEUED'
        CHECK (status IN ('QUEUED','READY','RUNNING','RETRY','DELIVERED','FAILED','CANCELLED')),
    attempts integer NOT NULL DEFAULT 0,
    run_after timestamptz NOT NULL DEFAULT now(),
    lease uuid,
    UNIQUE(event_id, endpoint_id),
    FOREIGN KEY (application_id, event_id) REFERENCES management.events(application_id, id),
    FOREIGN KEY (application_id, endpoint_id) REFERENCES management.endpoints(application_id, id)
);
CREATE INDEX jobs_due ON delivery.jobs(run_after) WHERE status IN ('READY','RETRY','RUNNING');
CREATE INDEX jobs_app ON delivery.jobs(application_id,event_id);
CREATE TABLE delivery.attempts (
    job_id uuid NOT NULL REFERENCES delivery.jobs(id),
    attempt integer NOT NULL,
    http_status integer,
    outcome text NOT NULL,
    finished_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY(job_id, attempt)
);

CREATE TABLE management.outbox (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    job_id uuid NOT NULL REFERENCES delivery.jobs(id),
    topic text NOT NULL DEFAULT 'relay.delivery.requested',
    available_at timestamptz NOT NULL DEFAULT now(),
    published_at timestamptz
);
CREATE INDEX outbox_pending ON management.outbox(available_at) WHERE published_at IS NULL;
