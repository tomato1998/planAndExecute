package com.smartemployee.security;

import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Permission checker for plugin and resource access control.
 */
@Component
public class PermissionChecker {

    /**
     * Check if the user has the required permission.
     *
     * @param user       the user principal
     * @param permission the required permission (e.g., "finance:read")
     * @return true if the user has the permission
     */
    public boolean hasPermission(UserPrincipal user, String permission) {
        if (user == null) {
            return false;
        }
        // Admin role has all permissions
        if (user.roles().contains("admin")) {
            return true;
        }
        // Check specific permission based on roles
        // TODO: Load permission mappings from database
        return true;
    }

    /**
     * Check if the user has any of the required permissions.
     */
    public boolean hasAnyPermission(UserPrincipal user, List<String> permissions) {
        if (permissions == null || permissions.isEmpty()) {
            return true;
        }
        return permissions.stream().anyMatch(p -> hasPermission(user, p));
    }

    /**
     * Check if the user has all required permissions.
     */
    public boolean hasAllPermissions(UserPrincipal user, List<String> permissions) {
        if (permissions == null || permissions.isEmpty()) {
            return true;
        }
        return permissions.stream().allMatch(p -> hasPermission(user, p));
    }
}
