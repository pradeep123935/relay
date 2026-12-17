package consumer

import (
	"context"
	"database/sql"
	"fmt"
	"log"
	"time"

	"github.com/twmb/franz-go/pkg/kgo"
)

// Ack only after the durable transition. Repeated records cannot restart a job.
func Run(ctx context.Context, db *sql.DB, broker string) error {
	client, err := kgo.NewClient(kgo.SeedBrokers(broker), kgo.ConsumerGroup("relay-workers-v1"),
		kgo.ConsumeTopics("relay.delivery.requested"), kgo.DisableAutoCommit(), kgo.BlockRebalanceOnPoll())
	if err != nil {
		return err
	}
	defer client.CloseAllowingRebalance()
	for ctx.Err() == nil {
		batch := client.PollRecords(ctx, 50)
		for _, e := range batch.Errors() {
			log.Printf("kafka partition %d: %v", e.Partition, e.Err)
		}
		records := batch.Records()
		for _, r := range records {
			// The topic contains only canonical job UUIDs, never the URL or secrets.
			if !validID(string(r.Value)) {
				log.Printf("invalid record at %d:%d", r.Partition, r.Offset)
				continue
			}
			if _, err := db.ExecContext(ctx, "UPDATE delivery.jobs SET status='READY' WHERE id=$1 AND status='QUEUED'", string(r.Value)); err != nil {
				return fmt.Errorf("persist delivery: %w", err)
			}
		}
		if len(records) > 0 {
			commit, cancel := context.WithTimeout(ctx, 10*time.Second)
			err := client.CommitRecords(commit, records...)
			cancel()
			if err != nil {
				return err
			}
		}
		client.AllowRebalance()
	}
	return ctx.Err()
}

func validID(s string) bool {
	if len(s) != 36 {
		return false
	}
	for i, c := range s {
		if i == 8 || i == 13 || i == 18 || i == 23 {
			if c != '-' {
				return false
			}
			continue
		}
		if !(c >= 'a' && c <= 'f' || c >= '0' && c <= '9') {
			return false
		}
	}
	return true
}
