package com.relay.management.outbox;

import jakarta.annotation.PreDestroy;
import java.util.Map;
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
    private record Message(UUID id, String job, String topic) {}
    private final JdbcTemplate db;
    private final KafkaProducer<String,String> producer;

    public OutboxPublisher(JdbcTemplate db, @Value("${relay.broker}") String broker) {
        this.db = db;
        producer = new KafkaProducer<>(Map.of("bootstrap.servers", broker, "acks", "all",
                "enable.idempotence", true, "max.block.ms", 5000, "request.timeout.ms", 5000,
                "delivery.timeout.ms", 15000), new StringSerializer(), new StringSerializer());
    }

    @Scheduled(fixedDelay = 300)
    public void publish() {
        // Claim in one short statement. No database locks span a Kafka round trip.
        var messages = db.query("""
                WITH due AS (
                    SELECT id FROM management.outbox WHERE published_at IS NULL AND available_at<=now()
                    ORDER BY available_at LIMIT 50 FOR UPDATE SKIP LOCKED
                )
                UPDATE management.outbox o SET available_at=now()+interval '30 seconds'
                FROM due WHERE o.id=due.id RETURNING o.id,o.job_id,o.topic
                """, (rs,n) -> new Message(rs.getObject(1,UUID.class), rs.getString(2), rs.getString(3)));
        for (Message message : messages) {
            try {
                producer.send(new ProducerRecord<>(message.topic(), message.job(), message.job()))
                        .get(20, TimeUnit.SECONDS);
                db.update("UPDATE management.outbox SET published_at=now() WHERE id=?", message.id());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception e) {
                log.warn("Publication deferred for outbox row {}", message.id(), e);
                return;
            }
        }
    }

    @PreDestroy
    public void close() {
        producer.close();
    }
}
