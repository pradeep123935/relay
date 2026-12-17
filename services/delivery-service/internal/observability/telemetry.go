package observability

import (
	"context"
	"fmt"
	"go.opentelemetry.io/otel"
	"go.opentelemetry.io/otel/attribute"
	"go.opentelemetry.io/otel/codes"
	"go.opentelemetry.io/otel/exporters/otlp/otlptrace/otlptracehttp"
	"go.opentelemetry.io/otel/propagation"
	"go.opentelemetry.io/otel/sdk/resource"
	sdk "go.opentelemetry.io/otel/sdk/trace"
	"go.opentelemetry.io/otel/trace"
	"net/http"
	"os"
	"sync/atomic"
	"time"
)

var attempts, retries, failed, success, elapsed atomic.Uint64

func Init(ctx context.Context) (func(), error) {
	if os.Getenv("OTEL_EXPORTER_OTLP_ENDPOINT") == "" {
		return func() {}, nil
	}
	exporter, err := otlptracehttp.New(ctx)
	if err != nil {
		return nil, err
	}
	provider := sdk.NewTracerProvider(sdk.WithBatcher(exporter), sdk.WithResource(resource.NewSchemaless(attribute.String("service.name", "relay-delivery"))))
	otel.SetTracerProvider(provider)
	return func() {
		ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		provider.Shutdown(ctx)
	}, nil
}

func Start(ctx context.Context, parent, name string, kind trace.SpanKind) (context.Context, trace.Span) {
	ctx = propagation.TraceContext{}.Extract(ctx, propagation.MapCarrier{"traceparent": parent})
	return otel.Tracer("relay").Start(ctx, name, trace.WithSpanKind(kind))
}

func Parent(ctx context.Context) string {
	carrier := propagation.MapCarrier{}
	propagation.TraceContext{}.Inject(ctx, carrier)
	return carrier["traceparent"]
}

func Record(span trace.Span, start time.Time, code int, status string) {
	attempts.Add(1)
	elapsed.Add(uint64(time.Since(start)))
	span.SetAttributes(attribute.Int("http.response.status_code", code), attribute.String("relay.outcome", status))
	switch status {
	case "DELIVERED":
		success.Add(1)
	case "RETRY":
		retries.Add(1)
	case "FAILED":
		failed.Add(1)
	}
	if status != "DELIVERED" {
		span.SetStatus(codes.Error, status)
	}
	span.End()
}

func Metrics(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Content-Type", "text/plain; version=0.0.4")
	fmt.Fprintf(w, "relay_attempts_total %d\nrelay_success_total %d\nrelay_retry_total %d\nrelay_failure_total %d\nrelay_attempt_seconds_total %f\n", attempts.Load(), success.Load(), retries.Load(), failed.Load(), float64(elapsed.Load())/1e9)
}
