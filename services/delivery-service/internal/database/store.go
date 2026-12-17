package database

import (
	"context"
	"database/sql"
	_ "github.com/lib/pq"
)

type Job struct {
	ID, Lease, EventID, URL, Secret string
	Body                            []byte
	Previous                        int
	Enabled                         bool
}

// A single statement claims one due job. Expired leases can be reclaimed.
func Claim(ctx context.Context, db *sql.DB) (Job, error) {
	var j Job
	err := db.QueryRowContext(ctx, `
 WITH due AS (
    SELECT id FROM delivery.jobs
    WHERE status IN ('READY','RETRY','RUNNING') AND run_after<=now()
    ORDER BY run_after LIMIT 1 FOR UPDATE SKIP LOCKED
 )
 UPDATE delivery.jobs j SET status='RUNNING', lease=gen_random_uuid(),run_after=now()+interval '30 seconds'
 FROM due, management.events e, management.endpoints p
 WHERE j.id=due.id AND e.id=j.event_id AND p.id=j.endpoint_id AND p.application_id=j.application_id
 RETURNING j.id,j.lease,j.event_id,j.url,p.signing_secret,j.attempts,p.enabled AND p.url=j.url,
 jsonb_build_object('id',e.id,'type',e.event_type,'data',e.data)::text`).Scan(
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
