package com.family.camp.security;

import java.io.Serializable;
import java.time.Instant;

/**
 * Authenticated admin stored in the HTTP session. Contains no credentials.
 *
 * @param passwordChangedAt    stamp of the password this session was opened with; a later change (or a
 *                             disabled account) revokes the session on its next request
 * @param usingInitialPassword the account still uses the shared initial password (warning banner only)
 */
public record AdminPrincipal(Long id, String username, String displayName, Instant passwordChangedAt,
        boolean usingInitialPassword) implements Serializable {
}
