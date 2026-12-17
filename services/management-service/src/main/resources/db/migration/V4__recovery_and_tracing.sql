ALTER TABLE delivery.jobs
    ADD COLUMN cycle_start integer NOT NULL DEFAULT 0,
    ADD COLUMN traceparent text NOT NULL DEFAULT '';
ALTER TABLE management.outbox ADD COLUMN traceparent text NOT NULL DEFAULT '';
ALTER TABLE management.endpoints
    ADD COLUMN rate_second timestamptz,
    ADD COLUMN rate_used integer NOT NULL DEFAULT 0,
    ADD COLUMN failures integer NOT NULL DEFAULT 0,
    ADD COLUMN blocked_until timestamptz,
    ADD COLUMN probe uuid;

CREATE TABLE delivery.replays (
    job_id uuid NOT NULL REFERENCES delivery.jobs(id),
    request_key varchar(128) NOT NULL,
    requested_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (job_id, request_key)
);
