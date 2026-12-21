package com.family.camp.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Locale;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.family.camp.config.AppProperties;

/**
 * HMAC-SHA256 hashing of identifiers (client IP, username, mobile) for security events and audit,
 * so raw values are never stored (docs/11, docs/17 §8.5). Output is 64 lowercase hex characters.
 */
@Component
public class HashingService {

    private static final Logger log = LoggerFactory.getLogger(HashingService.class);
    private static final String ALGORITHM = "HmacSHA256";

    private final SecretKeySpec key;

    public HashingService(AppProperties props) {
        String configured = props.security().hashKey();
        byte[] keyBytes;
        if (configured == null || configured.isBlank()) {
            keyBytes = new byte[32];
            new SecureRandom().nextBytes(keyBytes);
            log.warn("APP_HASH_KEY is not set: using a random per-start key; security-event hashes will not be "
                    + "comparable across restarts. Set APP_HASH_KEY in production.");
        } else {
            keyBytes = configured.getBytes(StandardCharsets.UTF_8);
        }
        this.key = new SecretKeySpec(keyBytes, ALGORITHM);
    }

    /** Returns null for null/blank input. Identifiers are trimmed and lower-cased first. */
    public String hash(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            byte[] digest = mac.doFinal(value.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
    }
}
