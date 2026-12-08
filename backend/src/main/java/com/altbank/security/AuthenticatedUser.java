package com.altbank.security;

import com.altbank.domain.Role;

/** Principal placed in the SecurityContext after JWT verification. */
public record AuthenticatedUser(long userId, String username, Role role, Long customerId) {}
