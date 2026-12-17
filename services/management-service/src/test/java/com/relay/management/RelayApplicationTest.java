package com.relay.management;

import com.relay.management.application.ApplicationController;
import com.relay.management.application.ApplicationController.Registration;
import com.relay.management.endpoint.EndpointController.Create;
import com.relay.management.endpoint.EndpointController.Patch;
import com.relay.management.endpoint.EndpointService;
import com.relay.management.event.EventTypeController;
import com.relay.management.event.EventTypeController.EventType;
import com.relay.management.security.ApiKeys;
import com.relay.management.subscription.Subscriptions;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "spring.datasource.url=${RELAY_TEST_URL}")
@EnabledIfEnvironmentVariable(named = "RELAY_TEST_URL", matches = ".+")
class RelayApplicationTest {
    @Autowired ApplicationController applications;
    @Autowired EventTypeController types;
    @Autowired EndpointService endpoints;
    @Autowired Subscriptions subscriptions;
    @Autowired ApiKeys keys;
    @Autowired JdbcTemplate db;

    @Test
    void routesByApplicationAndRollsBackInvalidReplacements() {
        var first = applications.register(new Registration("Flights")).getBody();
        var second = applications.register(new Registration("Other")).getBody();
        String bearer = "Bearer " + first.apiKey();
        assertEquals(first.id(), keys.authenticate(bearer));
        assertThrows(ResponseStatusException.class, () -> keys.authenticate("Bearer invalid"));
        assertNotEquals(first.apiKey(), db.queryForObject(
                "SELECT key_hash FROM management.api_keys WHERE application_id = ?", String.class, first.id()));
        types.define(bearer, new EventType("booking.confirmed"));
        types.define("Bearer " + second.apiKey(), new EventType("booking.cancelled"));
        var created = endpoints.create(first.id(),
                new Create("https://example.org/hooks", List.of("booking.confirmed")));
        assertEquals(List.of(created.id()), subscriptions.matchingEndpoints(first.id(), "booking.confirmed"));
        assertTrue(subscriptions.matchingEndpoints(second.id(), "booking.confirmed").isEmpty());
        assertThrows(ResponseStatusException.class, () -> endpoints.patch(second.id(), created.id(),
                new Patch(null, null, false)));
        assertThrows(ResponseStatusException.class, () -> endpoints.patch(first.id(), created.id(),
                new Patch(null, List.of("booking.cancelled"), false)));
        assertEquals(List.of(created), endpoints.list(first.id()));
        endpoints.patch(first.id(), created.id(), new Patch(null, null, false));
        assertTrue(subscriptions.matchingEndpoints(first.id(), "booking.confirmed").isEmpty());
    }
}
