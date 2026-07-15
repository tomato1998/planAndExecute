package com.smartemployee.security;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.Collection;
import java.util.List;

/**
 * Represents an authenticated user principal.
 */
public record UserPrincipal(
        String userId,
        String tenantId,
        List<String> roles
) {

    /**
     * Convert roles to Spring Security authorities.
     */
    public Collection<? extends GrantedAuthority> authorities() {
        return roles.stream()
                .map(role -> new SimpleGrantedAuthority("ROLE_" + role))
                .toList();
    }
}
