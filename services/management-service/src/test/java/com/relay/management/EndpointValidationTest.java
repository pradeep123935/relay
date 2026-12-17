package com.relay.management;

import com.relay.management.endpoint.EndpointController.Create;
import com.relay.management.endpoint.EndpointService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EndpointValidationTest {
    @Test
    void invalidDestinationsAreRejectedBeforeStorage() {
        var service = new EndpointService(null, null, false);
        for (String url : List.of("http://mock-receiver:8082/success", "https://user@example.org",
                "https://example.org/#frag", "file:///tmp/example", "no host", "https://example.org:65536")) {
            assertThrows(ResponseStatusException.class,
                    () -> service.create(UUID.randomUUID(), new Create(url, List.of("booking.confirmed"))));
        }
    }
}
