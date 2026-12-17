package com.relay.management.subscription;

import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

@Repository
public class Subscriptions {
    private final JdbcTemplate db;

    public Subscriptions(JdbcTemplate db) {
        this.db = db;
    }

    // Called inside the transaction that creates or locks the endpoint.
    public void replace(UUID app, UUID endpoint, List<String> types) {
        if (types == null || types.isEmpty() || types.size() > 100 ||
                types.stream().anyMatch(t -> t == null || t.isBlank() || t.length() > 100) ||
                new HashSet<>(types).size() != types.size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Provide 1 to 100 distinct event types");
        }
        db.update("DELETE FROM management.subscriptions WHERE application_id = ? AND endpoint_id = ?",
                app, endpoint);
        for (String type : types) {
            int added = db.update("""
                    INSERT INTO management.subscriptions(application_id, endpoint_id, event_type)
                    SELECT application_id, ?, name FROM management.event_types
                    WHERE application_id = ? AND name = ?
                    """, endpoint, app, type);
            if (added == 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Register each event type first");
            }
        }
    }

    public List<UUID> matchingEndpoints(UUID app, String eventType) {
        return db.queryForList("""
                SELECT s.endpoint_id FROM management.subscriptions s
                JOIN management.endpoints e ON e.application_id = s.application_id AND e.id = s.endpoint_id
                WHERE s.application_id = ? AND s.event_type = ? AND e.enabled
                """, UUID.class, app, eventType);
    }
}
