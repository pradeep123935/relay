package com.relay.management.outbox;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.*;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.propagation.TextMapGetter;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class TraceContext extends OncePerRequestFilter {
    private final SdkTracerProvider provider;
    private final Tracer tracer;

    public TraceContext(@Value("${OTEL_EXPORTER_OTLP_ENDPOINT:}") String endpoint) {
        var builder = SdkTracerProvider.builder().setResource(Resource.getDefault().toBuilder()
                .put(AttributeKey.stringKey("service.name"), "relay-management").build());
        if (!endpoint.isBlank()) {
            var exporter = OtlpHttpSpanExporter.builder().setEndpoint(endpoint + "/v1/traces").build();
            builder.addSpanProcessor(BatchSpanProcessor.builder(exporter).build());
        }
        provider = builder.build();
        tracer = provider.get("relay");
    }

    public static String current() {
        SpanContext span = Span.current().getSpanContext();
        // Use the version 00 sampling bit across SDKs with different flag support.
        return span.isValid() ? "00-" + span.getTraceId() + "-" + span.getSpanId() + "-"
                + (span.isSampled() ? "01" : "00") : "";
    }

    private Span start(String parent, String operation, SpanKind kind) {
        var ctx = W3CTraceContextPropagator.getInstance().extract(Context.root(), parent,
                new TextMapGetter<String>() {
                    public Iterable<String> keys(String value) { return List.of("traceparent"); }
                    public String get(String value, String key) { return "traceparent".equals(key) ? value : null; }
                });
        return tracer.spanBuilder(operation).setParent(ctx).setSpanKind(kind).startSpan();
    }

    public Span publish(String parent, String topic) {
        return start(parent, topic + " publish", SpanKind.PRODUCER);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String path = request.getRequestURI();
        if (!request.getMethod().equals("POST") || !(path.equals("/api/v1/events") || path.endsWith("/replay"))) {
            chain.doFilter(request, response);
            return;
        }
        Span span = start(request.getHeader("traceparent"), path.endsWith("/replay") ? "delivery.replay" : "event.accept", SpanKind.SERVER);
        try (var scope = span.makeCurrent()) {
            String traceId = span.getSpanContext().getTraceId();
            String correlation = request.getHeader("X-Correlation-ID");
            if (correlation == null || !correlation.matches("[a-zA-Z0-9._:-]{1,96}")) correlation = traceId;
            response.setHeader("X-Correlation-ID", correlation);
            response.setHeader("X-Trace-Id", traceId);
            org.slf4j.LoggerFactory.getLogger(TraceContext.class).atInfo()
                    .addKeyValue("trace_id", traceId).addKeyValue("correlation_id", correlation)
                    .log("Relay event request");
            chain.doFilter(request, response);
            span.setAttribute("http.response.status_code", response.getStatus());
        } finally {
            span.end();
        }
    }

    @PreDestroy
    public void close() { provider.close(); }
}
