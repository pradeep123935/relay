package com.relay.management.endpoint;

import com.relay.management.security.ApiKeys;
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

    private final EndpointService service;
    private final ApiKeys keys;

    public EndpointController(EndpointService service, ApiKeys keys) {
        this.service = service;
        this.keys = keys;
    }

    @GetMapping
    public List<Endpoint> list(@RequestHeader(value = "Authorization", required = false) String auth) {
        return service.list(keys.authenticate(auth));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Endpoint create(@RequestHeader(value = "Authorization", required = false) String auth,
                           @RequestBody Create request) {
        return service.create(keys.authenticate(auth), request);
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
