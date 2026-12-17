package com.relay.management.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ApiKeys {
    private final SecureRandom random = new SecureRandom();
    private final JdbcTemplate db;

    public ApiKeys(JdbcTemplate db) {
        this.db = db;
    }

    public String issue(UUID application) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String key = "relay_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        db.update("INSERT INTO management.api_keys(key_hash, application_id) VALUES (?, ?)",
                digest(key), application);
        return key;
    }

    public UUID authenticate(String header) {
        if (header != null && header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            var matches = db.queryForList("""
                    SELECT application_id FROM management.api_keys
                    WHERE key_hash = ? AND revoked_at IS NULL
                    """, UUID.class, digest(header.substring(7)));
            if (!matches.isEmpty()) return matches.getFirst();
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Valid bearer key required");
    }

    private String digest(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
