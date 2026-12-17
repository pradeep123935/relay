package com.relay.management.event;

import com.relay.management.security.ApiKeys;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/event-types")
public class EventTypeController {
    public record EventType(String name) {}
    private final JdbcTemplate db;
    private final ApiKeys keys;

    public EventTypeController(JdbcTemplate db, ApiKeys keys) {
        this.db = db;
        this.keys = keys;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public EventType define(@RequestHeader(value = "Authorization", required = false) String auth,
                            @RequestBody EventType type) {
        UUID app = keys.authenticate(auth);
        String name = type.name();
        if (name == null || name.length() > 100 || !name.matches("[a-z][a-z0-9_]*([.][a-z][a-z0-9_]*)+")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use an event name like booking.confirmed");
        }
        db.update("INSERT INTO management.event_types(application_id, name) VALUES (?, ?)", app, name);
        return type;
    }

    @GetMapping
    public List<EventType> list(@RequestHeader(value = "Authorization", required = false) String auth) {
        return db.query("SELECT name FROM management.event_types WHERE application_id = ? ORDER BY name",
                (rs, row) -> new EventType(rs.getString(1)), keys.authenticate(auth));
    }
}
