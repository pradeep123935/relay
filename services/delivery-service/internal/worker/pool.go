package worker

import (
	"context"
	"database/sql"
	"errors"
	"github.com/pradeep123935/relay/services/delivery-service/internal/observability"
	"go.opentelemetry.io/otel/trace"
	"log"
	"math/rand/v2"
	"time"

	"github.com/pradeep123935/relay/services/delivery-service/internal/database"
	"github.com/pradeep123935/relay/services/delivery-service/internal/retry"
)

func (s *Sender) Run(ctx context.Context, db *sql.DB, limit int) {
	for ctx.Err() == nil {
		j, err := database.Claim(ctx, db, limit)
		if err != nil {
			if !errors.Is(err, sql.ErrNoRows) {
				log.Printf("claim: %v", err)
				time.Sleep(time.Second)
			}
			select {
			case <-ctx.Done():
				return
			case <-time.After(60 * time.Millisecond):
			}
			continue
		}
		child, span := observability.Start(ctx, j.Parent, "webhook.post", trace.SpanKindClient)
		start := time.Now()
		status, code, delay := "CANCELLED", 0, 0
		if j.Enabled {
			status = "FAILED"
			if s.permitted(j.URL) {
				var after int
				code, after = s.post(child, j)
				if ctx.Err() != nil {
					span.End()
					return
				}
				if code >= 200 && code < 300 {
					status = "DELIVERED"
				} else if (code == 0 || retry.Retryable(code)) && j.Previous-j.CycleStart < 3 {
					status = "RETRY"
					delay = max(after, (1<<(j.Previous-j.CycleStart))+rand.IntN(2))
				}
			}
		}
		if status == "CANCELLED" {
			span.End()
		} else {
			observability.Record(span, start, code, status)
		}
		if err := database.Finish(ctx, db, j, status, code, delay); err != nil {
			log.Printf("finish %s: %v", j.ID, err)
		}
	}
}
