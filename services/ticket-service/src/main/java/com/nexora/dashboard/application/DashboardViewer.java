package com.nexora.dashboard.application;

import java.util.Set;

import com.nexora.user.entity.RoleCode;

/** Identity and roles used to scope the ticket aggregate. */
public record DashboardViewer(long userId, Set<RoleCode> roles) {

    public DashboardViewer {
        roles = Set.copyOf(roles);
    }
}
