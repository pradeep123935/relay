package database

import (
	"context"
	"database/sql"
	_ "github.com/lib/pq"
)

type Job struct {
	ID, Lease, EventID, URL, Secret string
	Body                            []byte
	Parent, Endpoint                string
	CycleStart                      int
	Previous                        int
	Enabled                         bool
}

// A single statement claims one due job. Expired leases can be reclaimed.
func Claim(ctx context.Context, db *sql.DB, limit int) (Job, error) {
	var j Job
	err := db.QueryRowContext(ctx, `
 WITH due AS (
    SELECT j.id, j.endpoint_id, j.application_id,gen_random_uuid() AS token
    FROM delivery.jobs j JOIN management.endpoints p
      ON p.id=j.endpoint_id AND p.application_id=j.application_id
    WHERE j.status IN ('READY','RETRY','RUNNING') AND j.run_after<=now()
      AND (p.blocked_until IS NULL OR p.blocked_until<=now())
      AND (p.rate_second IS DISTINCT FROM date_trunc('second',now()) OR p.rate_used<$1)
    ORDER BY j.run_after LIMIT 1 FOR UPDATE OF j,p SKIP LOCKED
 ), admission AS (
    UPDATE management.endpoints p SET
      rate_used=CASE WHEN rate_second=date_trunc('second',now()) THEN rate_used+1 ELSE 1 END,
      rate_second=date_trunc('second',now()),
      probe=CASE WHEN blocked_until IS NOT NULL THEN due.token END,
      blocked_until=CASE WHEN blocked_until IS NOT NULL THEN now()+interval '30 seconds' END
    FROM due WHERE p.id=due.endpoint_id AND p.application_id=due.application_id
    RETURNING due.id AS job_id,due.token,p.url,p.enabled,p.signing_secret
 )
 UPDATE delivery.jobs j SET status='RUNNING',lease=p.token,run_after=now()+interval '30 seconds'
 FROM admission p,management.events e WHERE j.id=p.job_id AND e.id=j.event_id
 RETURNING j.traceparent,j.endpoint_id,j.cycle_start,j.id,j.lease,j.event_id,j.url,p.signing_secret,j.attempts,p.enabled AND p.url=j.url,
 jsonb_build_object('id',e.id,'type',e.event_type,'data',e.data)::text`, limit).Scan(&j.Parent, &j.Endpoint, &j.CycleStart,
		&j.ID, &j.Lease, &j.EventID, &j.URL, &j.Secret, &j.Previous, &j.Enabled, &j.Body)
	return j, err
}

// A stale worker cannot overwrite a newer lease or append another attempt.
func Finish(ctx context.Context, db *sql.DB, j Job, status string, code, delay int) error {
	tx, err := db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	result, err := tx.ExecContext(ctx, `UPDATE delivery.jobs SET status=$1, lease=NULL,
 attempts=attempts+CASE WHEN $1='CANCELLED' THEN 0 ELSE 1 END,
 run_after=now()+$2::integer*interval '1 second'
 WHERE id=$3 AND lease=$4`, status, delay, j.ID, j.Lease)
	if err != nil {
		return err
	}
	n, err := result.RowsAffected()
	if err != nil || n == 0 {
		return err
	}
	// Only the current half-open probe may close an open circuit.
	transient := code == 429 || code >= 500 || (code == 0 && status != "CANCELLED")
	_, err = tx.ExecContext(ctx, `UPDATE management.endpoints p SET
    failures=CASE WHEN $1::boolean THEN failures+1 ELSE 0 END,
    blocked_until=CASE WHEN $1 AND failures>=2 THEN now()+interval '10 seconds' END,
    probe=NULL
 FROM delivery.jobs j WHERE j.id=$2 AND p.application_id=j.application_id AND p.id=j.endpoint_id
 AND (p.blocked_until IS NULL OR p.probe=$3)`, transient, j.ID, j.Lease)
	if err != nil {
		return err
	}
	if status != "CANCELLED" {
		_, err = tx.ExecContext(ctx, "INSERT INTO delivery.attempts(job_id,attempt,http_status,outcome) VALUES ($1,$2,NULLIF($3::integer,0),$4)", j.ID, j.Previous+1, code, status)
		if err != nil {
			return err
		}
	}
	if status == "FAILED" {
		_, err = tx.ExecContext(ctx, "INSERT INTO management.outbox(job_id,topic) VALUES ($1,'relay.delivery.dlq')", j.ID)
		if err != nil {
			return err
		}
	}
	return tx.Commit()
}
