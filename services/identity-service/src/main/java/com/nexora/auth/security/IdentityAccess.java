package com.nexora.auth.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.nexora.user.entity.RoleCode;
import com.nexora.user.entity.UserStatus;
import com.nexora.user.repository.AppUserRepository;

@Component("identityAccess")
public class IdentityAccess {

    private final AppUserRepository users;

    public IdentityAccess(AppUserRepository users) {
        this.users = users;
    }

    @Transactional(readOnly = true)
    public boolean isCurrentAdmin(Authentication authentication) {
        if (!(authentication instanceof JwtAuthenticationToken token)) return false;
        Jwt jwt = token.getToken();
        try {
            long id = Long.parseLong(jwt.getSubject());
            if (id <= 0) return false;
            return users.findByIdWithRoles(id)
                    .filter(user -> user.getStatus() == UserStatus.ACTIVE)
                    .map(user -> user.getRoleAssignments().stream()
                            .anyMatch(role -> role.getRole().getCode() == RoleCode.ADMIN))
                    .orElse(false);
        } catch (NumberFormatException exception) {
            return false;
        }
    }
}
