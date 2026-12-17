package com.relay.management.common;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
public class MetricsController {
    private final JdbcTemplate db;

    public MetricsController(JdbcTemplate db) { this.db = db; }

    @GetMapping(value="/metrics", produces="text/plain;version=0.0.4")
    public String metrics() {
        var result = new StringBuilder();
        result.append("relay_outbox_pending ").append(count("SELECT count(*) FROM management.outbox WHERE published_at IS NULL")).append('\n');
        result.append("relay_circuits_open ").append(count("SELECT count(*) FROM management.endpoints WHERE blocked_until IS NOT NULL")).append('\n');
        result.append("relay_replays_total ").append(count("SELECT count(*) FROM delivery.replays")).append('\n');
        result.append("relay_events_total ").append(count("SELECT count(*) FROM management.events")).append('\n');
        var counts = db.queryForList("SELECT status, count(*) AS n FROM delivery.jobs GROUP BY status");
        for (var row : counts) {
            result.append("relay_jobs{status=\"").append(row.get("status")).append("\"} ").append(row.get("n")).append('\n');
        }
        return result.toString();
    }

    private Long count(String sql) { return db.queryForObject(sql, Long.class); }
}
