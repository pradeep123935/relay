package com.relay.management.application;

import com.relay.management.security.ApiKeys;
import java.util.List;
import java.util.UUID;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/applications")
public class ApplicationController {
    public record Registration(String name) {}
    public record Application(UUID id, String name) {}
    public record Created(UUID id, String name, String apiKey) {}

    private final JdbcTemplate db;
    private final ApiKeys keys;

    public ApplicationController(JdbcTemplate db, ApiKeys keys) {
        this.db = db;
        this.keys = keys;
    }

    @PostMapping
    @Transactional
    public ResponseEntity<Created> register(@RequestBody Registration request) {
        String name = request.name() == null ? "" : request.name().strip();
        if (name.isEmpty() || name.length() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Name must contain 1 to 100 characters");
        }
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO management.applications(id, name) VALUES (?, ?)", id, name);
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(new Created(id, name, keys.issue(id)));
    }

    @GetMapping
    public List<Application> list(@RequestHeader(value = "Authorization", required = false) String auth) {
        UUID id = keys.authenticate(auth);
        return db.query("SELECT name FROM management.applications WHERE id = ?",
                (rs, row) -> new Application(id, rs.getString(1)), id);
    }
}
