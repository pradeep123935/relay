package com.relay.management.outbox;

import jakarta.annotation.PreDestroy;
import java.util.Map;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.concurrent.Future;
import org.apache.kafka.clients.producer.RecordMetadata;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnProperty(name = "relay.kafka-enabled", havingValue = "true")
public class OutboxPublisher {
    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private record Message(UUID id, String job, String topic, String parent) {}
    private final TraceContext traces;
    private final JdbcTemplate db;
    private final KafkaProducer<String,String> producer;

    public OutboxPublisher(JdbcTemplate db, @Value("${relay.broker}") String broker, TraceContext traces) {
        this.traces = traces;
        this.db = db;
        producer = new KafkaProducer<>(Map.of("bootstrap.servers", broker, "acks", "all",
                "enable.idempotence", true, "max.block.ms", 5000, "request.timeout.ms", 5000,
                "delivery.timeout.ms", 15000), new StringSerializer(), new StringSerializer());
    }

    @Scheduled(fixedDelay = 60)
    public void publish() {
        // Claim in one short statement. No database locks span a Kafka round trip.
        var messages = db.query("""
                WITH due AS (
                    SELECT id FROM management.outbox WHERE published_at IS NULL AND available_at<=now()
                    ORDER BY available_at LIMIT 50 FOR UPDATE SKIP LOCKED
                )
                UPDATE management.outbox o SET available_at=now()+interval '30 seconds'
                FROM due WHERE o.id=due.id RETURNING o.id,o.job_id,o.topic,o.traceparent
                """, (rs,n) -> new Message(rs.getObject(1,UUID.class), rs.getString(2), rs.getString(3),rs.getString(4)));
        // Pipeline sends so Kafka can combine records into batches.
        var pending = new ArrayList<Future<RecordMetadata>>();
        for (Message message : messages) {
            var span = traces.publish(message.parent(), message.topic());
            try (var scope = span.makeCurrent()) {
                var record = new ProducerRecord<>(message.topic(), message.job(), message.job());
                record.headers().add("traceparent", TraceContext.current().getBytes(StandardCharsets.US_ASCII));
                pending.add(producer.send(record, (metadata, error) -> {
                    if (error != null) span.setStatus(io.opentelemetry.api.trace.StatusCode.ERROR);
                    span.end();
                }));
            } catch (RuntimeException ex) {
                span.end();
                log.warn("Send deferred for {}", message.id(), ex);
                break;
            }
        }
        var confirmed = new ArrayList<Object[]>();
        for (int i = 0; i < pending.size(); i++) {
            try {
                pending.get(i).get(20, TimeUnit.SECONDS);
                confirmed.add(new Object[]{messages.get(i).id()});
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception ex) {
                log.warn("Publication deferred for {}", messages.get(i).id(), ex);
            }
        }
        if (!confirmed.isEmpty()) {
            db.batchUpdate("UPDATE management.outbox SET published_at=now() WHERE id=?", confirmed);
        }
    }

    @PreDestroy
    public void close() {
        producer.close();
    }
}
