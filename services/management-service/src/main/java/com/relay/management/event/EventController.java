package com.relay.management.event;

import com.relay.management.outbox.TraceContext;
import com.relay.management.security.ApiKeys;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/events")
public class EventController {
    public record Publish(String type, JsonNode data) {}
    public record Receipt(UUID eventId, String type, int deliveryCount) {}

    private final JdbcTemplate db;
    private final ApiKeys keys;

    public EventController(JdbcTemplate db, ApiKeys keys) {
        this.db = db;
        this.keys = keys;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Transactional
    public Receipt publish(@RequestHeader(value="Authorization", required=false) String auth,
                           @RequestHeader("Idempotency-Key") String key, @RequestBody Publish input) {
        UUID app = keys.authenticate(auth);
        if (!key.matches("[!-~]{1,128}") || input.type() == null || input.type().length() > 100
                || input.data() == null || !input.data().isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Provide a key, event type and JSON object data");
        }
        String json = input.data().toString();
        if (json.getBytes(StandardCharsets.UTF_8).length > 262144) {
            throw new ResponseStatusException(HttpStatus.valueOf(413), "Event data exceeds 256 KiB");
        }
        List<UUID> inserted = db.queryForList("""
                INSERT INTO management.events(application_id, event_type, request_key, data)
                SELECT application_id, name, ?, CAST(? AS jsonb)
                FROM management.event_types WHERE application_id = ? AND name = ?
                ON CONFLICT (application_id, request_key) DO NOTHING RETURNING id
                """, UUID.class, key, json, app, input.type());
        if (inserted.isEmpty()) {
            // A separate statement sees the winner of a concurrent insert under READ COMMITTED.
            var existing = db.queryForList("""
                    SELECT id FROM management.events WHERE application_id = ? AND request_key = ?
                    AND event_type = ? AND data = CAST(? AS jsonb)
                    """, UUID.class, app, key, input.type(), json);
            if (!existing.isEmpty()) return receipt(app, existing.getFirst());
            if (Boolean.TRUE.equals(db.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM management.events WHERE application_id = ? AND request_key = ?)
                    """, Boolean.class, app, key))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Key already used for another event");
            }
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown event type");
        }
        UUID id = inserted.getFirst();
        int count = db.update("""
                WITH jobs AS (
                    INSERT INTO delivery.jobs(application_id,event_id,endpoint_id,url)
                    SELECT e.application_id, ?, e.id, e.url FROM management.endpoints e
                    JOIN management.subscriptions s ON e.id=s.endpoint_id AND e.application_id=s.application_id
                    WHERE e.application_id=? AND e.enabled AND s.event_type=?
                    RETURNING id
                )
                INSERT INTO management.outbox(job_id,traceparent) SELECT id, ? FROM jobs
                """, id, app, input.type(), TraceContext.current());
        return new Receipt(id, input.type(), count);
    }

    @GetMapping("/{id}")
    public Receipt get(@RequestHeader(value="Authorization", required=false) String auth, @PathVariable UUID id) {
        return receipt(keys.authenticate(auth), id);
    }

    private Receipt receipt(UUID app, UUID id) {
        return db.query("""
                SELECT e.event_type, count(j.id) FROM management.events e
                LEFT JOIN delivery.jobs j ON j.event_id=e.id
                WHERE e.application_id=? AND e.id=? GROUP BY e.event_type
                """, (rs, n) -> new Receipt(id, rs.getString(1), rs.getInt(2)), app, id)
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }
}
