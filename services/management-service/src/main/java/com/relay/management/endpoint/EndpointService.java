package com.relay.management.endpoint;

import com.relay.management.endpoint.EndpointController.*;
import com.relay.management.subscription.Subscriptions;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class EndpointService {
    private static final String SELECT = """
            SELECT e.id, e.url, e.enabled,
                   (SELECT string_agg(s.event_type, ',' ORDER BY s.event_type)
                    FROM management.subscriptions s
                    WHERE s.application_id = e.application_id AND s.endpoint_id = e.id) AS types
            FROM management.endpoints e WHERE e.application_id = ?
            """;
    private static final RowMapper<Endpoint> ROW = (rs, row) -> new Endpoint(
            rs.getObject("id", UUID.class), rs.getString("url"), rs.getBoolean("enabled"),
            List.of(rs.getString("types").split(",")));

    private final JdbcTemplate db;
    private final Subscriptions subscriptions;
    private final boolean allowMock;

    public EndpointService(JdbcTemplate db, Subscriptions subscriptions,
                           @Value("${relay.allow-mock}") boolean allowMock) {
        this.db = db;
        this.subscriptions = subscriptions;
        this.allowMock = allowMock;
    }

    public List<Endpoint> list(UUID app) {
        return db.query(SELECT + " ORDER BY e.created_at, e.id", ROW, app);
    }

    @Transactional
    public Endpoint create(UUID app, Create input) {
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO management.endpoints(application_id, id, url) VALUES (?, ?, ?)",
                app, id, validate(input.url()));
        subscriptions.replace(app, id, input.eventTypes());
        return read(app, id);
    }

    @Transactional
    public Endpoint patch(UUID app, UUID id, Patch input) {
        if (input.url() == null && input.enabled() == null && input.eventTypes() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Provide at least one change");
        }
        String url = input.url() == null ? null : validate(input.url());
        int changed = db.update("""
                UPDATE management.endpoints SET url = coalesce(?, url), enabled = coalesce(?, enabled)
                WHERE application_id = ? AND id = ?
                """, url, input.enabled(), app, id);
        if (changed == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Endpoint not found");
        if (input.eventTypes() != null) subscriptions.replace(app, id, input.eventTypes());
        return read(app, id);
    }

    private Endpoint read(UUID app, UUID id) {
        return db.queryForObject(SELECT + " AND e.id = ?", ROW, app, id);
    }

    private String validate(String url) {
        if (url != null && url.length() <= 2048) {
            try {
                URI uri = URI.create(url);
                boolean mock = allowMock && "http".equals(uri.getScheme())
                        && "mock-receiver:8082".equals(uri.getRawAuthority());
                if ((mock || "https".equalsIgnoreCase(uri.getScheme())) && uri.getHost() != null
                        && uri.getUserInfo() == null && uri.getFragment() == null
                        && uri.getPort() != 0 && uri.getPort() <= 65535) return url;
            } catch (IllegalArgumentException ignored) {
                // Return the same validation message for malformed and unsupported URLs.
            }
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expected HTTPS URL without credentials or fragment");
    }
}
