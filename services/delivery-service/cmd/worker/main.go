package main

import (
	"context"
	"database/sql"
	"github.com/pradeep123935/relay/services/delivery-service/internal/observability"
	"log"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"strconv"
	"sync"
	"syscall"
	"time"

	"github.com/pradeep123935/relay/services/delivery-service/internal/consumer"
	"github.com/pradeep123935/relay/services/delivery-service/internal/health"
	"github.com/pradeep123935/relay/services/delivery-service/internal/worker"
)

func main() {
	slog.SetDefault(slog.New(slog.NewJSONHandler(os.Stdout, nil)))
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	shutdown, err := observability.Init(ctx)
	if err != nil {
		log.Fatal(err)
	}
	defer shutdown()
	limit := 200
	if raw := os.Getenv("ENDPOINT_RPS"); raw != "" {
		limit, err = strconv.Atoi(raw)
		if err != nil || limit < 1 || limit > 100000 {
			log.Fatal("invalid ENDPOINT_RPS")
		}
	}
	db, err := sql.Open("postgres", "connect_timeout=5 sslmode=disable")
	if err != nil {
		log.Fatal(err)
	}
	defer db.Close()
	db.SetMaxOpenConns(10)
	broker := os.Getenv("KAFKA_BROKER")
	if broker == "" {
		broker = "localhost:9092"
	}
	sender := worker.NewSender(os.Getenv("WEBHOOK_HOSTS"), os.Getenv("ALLOW_MOCK") == "true")
	var group sync.WaitGroup
	workers := 4
	if raw := os.Getenv("WORKERS"); raw != "" {
		workers, err = strconv.Atoi(raw)
		if err != nil || workers < 1 || workers > 32 {
			log.Fatal("WORKERS must be 1..32")
		}
	}
	log.Printf("starting %d workers", workers)
	for range workers {
		group.Go(func() { sender.Run(ctx, db, limit) })
	}
	group.Go(func() {
		for ctx.Err() == nil {
			if err := consumer.Run(ctx, db, broker); err != nil && ctx.Err() == nil {
				log.Printf("consumer: %v", err)
				time.Sleep(time.Second)
			}
		}
	})
	mux := http.NewServeMux()
	mux.HandleFunc("GET /metrics", observability.Metrics)
	mux.HandleFunc("GET /health", health.Live)
	server := http.Server{Addr: ":8081", Handler: mux, ReadHeaderTimeout: 5 * time.Second}
	go func() {
		if err := server.ListenAndServe(); err != http.ErrServerClosed {
			log.Fatal(err)
		}
	}()
	<-ctx.Done()
	server.Close()
	group.Wait()
}
