package com.relay.management.endpoint;

import com.relay.management.security.ApiKeys;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/endpoints")
public class EndpointController {
    public record Create(String url, List<String> eventTypes) {}
    public record Patch(String url, List<String> eventTypes, Boolean enabled) {}
    public record Endpoint(UUID id, String url, boolean enabled, List<String> eventTypes) {}

    public record Created(UUID id, String url, boolean enabled, List<String> eventTypes, String signingSecret) {}
    private final JdbcTemplate db;
    private final EndpointService service;
    private final ApiKeys keys;

    public EndpointController(EndpointService service, ApiKeys keys, JdbcTemplate db) {
        this.db = db;
        this.service = service;
        this.keys = keys;
    }

    @GetMapping
    public List<Endpoint> list(@RequestHeader(value = "Authorization", required = false) String auth) {
        return service.list(keys.authenticate(auth));
    }

    @PostMapping
    public ResponseEntity<Created> create(@RequestHeader(value = "Authorization", required = false) String auth,
                           @RequestBody Create request) {
        UUID app = keys.authenticate(auth);
        Endpoint e = service.create(app, request);
        String secret = db.queryForObject(
                "SELECT signing_secret FROM management.endpoints WHERE application_id=? AND id=?",
                String.class, app, e.id());
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(new Created(e.id(), e.url(), e.enabled(), e.eventTypes(), secret));
    }

    @PatchMapping("/{id}")
    public Endpoint patch(@RequestHeader(value = "Authorization", required = false) String auth,
                          @PathVariable UUID id, @RequestBody Patch request) {
        return service.patch(keys.authenticate(auth), id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disable(@RequestHeader(value = "Authorization", required = false) String auth,
                        @PathVariable UUID id) {
        service.patch(keys.authenticate(auth), id, new Patch(null, null, false));
    }
}
