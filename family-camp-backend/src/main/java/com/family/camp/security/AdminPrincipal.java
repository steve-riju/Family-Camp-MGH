package com.family.camp.security;

import java.io.Serializable;

/** Authenticated admin stored in the HTTP session. Contains no credentials. */
public record AdminPrincipal(Long id, String username, String displayName) implements Serializable {
}
