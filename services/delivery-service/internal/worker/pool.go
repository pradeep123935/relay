package worker

import (
	"context"
	"database/sql"
	"errors"
	"log"
	"math/rand/v2"
	"time"

	"github.com/pradeep123935/relay/services/delivery-service/internal/database"
	"github.com/pradeep123935/relay/services/delivery-service/internal/retry"
)

func (s *Sender) Run(ctx context.Context, db *sql.DB) {
	for ctx.Err() == nil {
		j, err := database.Claim(ctx, db)
		if err != nil {
			if !errors.Is(err, sql.ErrNoRows) {
				log.Printf("claim: %v", err)
				time.Sleep(time.Second)
			}
			select {
			case <-ctx.Done():
				return
			case <-time.After(300 * time.Millisecond):
			}
			continue
		}
		status, code, delay := "CANCELLED", 0, 0
		if j.Enabled {
			status = "FAILED"
			if s.permitted(j.URL) {
				var after int
				code, after = s.post(ctx, j)
				if ctx.Err() != nil {
					return
				}
				if code >= 200 && code < 300 {
					status = "DELIVERED"
				} else if (code == 0 || retry.Retryable(code)) && j.Previous < 3 {
					status = "RETRY"
					delay = max(after, (1<<j.Previous)+rand.IntN(2))
				}
			}
		}
		if err := database.Finish(ctx, db, j, status, code, delay); err != nil {
			log.Printf("finish %s: %v", j.ID, err)
		}
	}
}
