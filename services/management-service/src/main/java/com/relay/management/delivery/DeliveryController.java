package com.relay.management.delivery;

import com.relay.management.security.ApiKeys;
import org.springframework.transaction.annotation.Transactional;
import com.relay.management.outbox.TraceContext;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/deliveries")
public class DeliveryController {
    public record Delivery(UUID id, UUID eventId, UUID endpointId, String status, int attempts) {}
    public record Attempt(int attempt, Integer httpStatus, String outcome, OffsetDateTime finishedAt) {}

    private final JdbcTemplate db;
    private final ApiKeys keys;

    public DeliveryController(JdbcTemplate db, ApiKeys keys) {
        this.db = db;
        this.keys = keys;
    }

    @PostMapping("/{id}/replay")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Transactional
    public void replay(@RequestHeader(value="Authorization", required=false) String auth,
                       @RequestHeader("Idempotency-Key") String key, @PathVariable UUID id) {
        UUID app = keys.authenticate(auth);
        if (!key.matches("[!-~]{1,128}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var states = db.queryForList("""
                SELECT j.status='FAILED' AND e.enabled AND e.url=j.url FROM delivery.jobs j
                JOIN management.endpoints e ON e.application_id=j.application_id AND e.id=j.endpoint_id
                WHERE j.application_id=? AND j.id=? FOR UPDATE OF j
                """, Boolean.class, app, id);
        if (states.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        int created = db.update("""
                INSERT INTO delivery.replays(job_id,request_key) VALUES (?,?) ON CONFLICT DO NOTHING
                """, id, key);
        if (created == 0) return;
        if (!states.getFirst()) throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Replay requires a failed delivery and the original enabled endpoint");
        db.update("""
                UPDATE delivery.jobs SET status='QUEUED',cycle_start=attempts,run_after=now()
                WHERE id=?
                """, id);
        db.update("INSERT INTO management.outbox(job_id,traceparent) VALUES (?,?)", id, TraceContext.current());
    }

    @GetMapping
    public List<Delivery> list(@RequestHeader(value="Authorization", required=false) String auth,
                               @RequestParam(required=false) UUID eventId) {
        return db.query("""
                SELECT j.id,j.event_id,j.endpoint_id,j.status,j.attempts FROM delivery.jobs j
                JOIN management.events e ON j.event_id=e.id
                WHERE j.application_id=? AND (CAST(? AS uuid) IS NULL OR j.event_id=?)
                ORDER BY e.created_at DESC,j.id LIMIT 500
                """, (rs, n) -> new Delivery(rs.getObject(1,UUID.class), rs.getObject(2,UUID.class),
                        rs.getObject(3,UUID.class), rs.getString(4), rs.getInt(5)),
                keys.authenticate(auth), eventId, eventId);
    }

    @GetMapping("/{id}/attempts")
    public List<Attempt> history(@RequestHeader(value="Authorization", required=false) String auth,
                                 @PathVariable UUID id) {
        UUID app = keys.authenticate(auth);
        if (!Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM delivery.jobs WHERE application_id=? AND id=?)
                """, Boolean.class, app, id))) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return db.query("""
                SELECT attempt,http_status,outcome,finished_at FROM delivery.attempts WHERE job_id=? ORDER BY attempt
                """, (rs, n) -> new Attempt(rs.getInt(1), rs.getObject(2,Integer.class),
                        rs.getString(3), rs.getObject(4,OffsetDateTime.class)), id);
    }
}
