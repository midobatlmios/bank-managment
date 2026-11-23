package com.bank.management.common.web.security;

import java.util.Set;

public record CurrentUser(long userId, Set<String> roles) {
    public CurrentUser {
        roles = Set.copyOf(roles);
    }

    public boolean hasRole(String role) {
        return roles.contains(role);
    }
}
