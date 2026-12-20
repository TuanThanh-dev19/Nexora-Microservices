package com.nexora.user.controller;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.transaction.annotation.Transactional;

import com.nexora.user.entity.AppUser;
import com.nexora.user.repository.AppUserRepository;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import io.swagger.v3.oas.annotations.Hidden;

@Hidden
@RestController
@RequestMapping("/internal/v1/users")
public class InternalUserController {

    private final AppUserRepository users;
    private final byte[] serviceKey;

    public InternalUserController(AppUserRepository users,
            @Value("${app.internal.service-key}") String serviceKey) {
        if (serviceKey.length() < 32) {
            throw new IllegalArgumentException("INTERNAL_SERVICE_KEY must contain at least 32 characters");
        }
        this.users = users;
        this.serviceKey = serviceKey.getBytes(StandardCharsets.UTF_8);
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public UserIdentity get(@RequestHeader(value = "X-Nexora-Service-Key", required = false) String key,
            @PathVariable Long id) {
        verifyKey(key);
        AppUser user = users.findByIdWithRoles(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return UserIdentity.from(user);
    }

    @GetMapping("/technicians")
    @Transactional(readOnly = true)
    public List<UserIdentity> technicians(
            @RequestHeader(value = "X-Nexora-Service-Key", required = false) String key) {
        verifyKey(key);
        List<Long> ids = users.findAll().stream().map(AppUser::getId).toList();
        if (ids.isEmpty()) return List.of();
        return users.findAllByIdWithRoles(ids).stream().map(UserIdentity::from)
                .filter(user -> user.roles().contains("TECHNICIAN")).toList();
    }

    @PostMapping("/resolve-batch")
    @Transactional(readOnly = true)
    public List<UserIdentity> resolveBatch(
            @RequestHeader(value = "X-Nexora-Service-Key", required = false) String key,
            @Valid @RequestBody BatchRequest request) {
        verifyKey(key);
        if (request.ids().stream().anyMatch(id -> id == null || id <= 0)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "IDs must be positive");
        }
        return users.findAllByIdWithRoles(request.ids()).stream().map(UserIdentity::from).toList();
    }

    private void verifyKey(String key) {
        byte[] supplied = key == null ? new byte[0] : key.getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(serviceKey, supplied)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
    }

    public record BatchRequest(@NotEmpty @Size(max = 200) List<Long> ids) {}

    public record UserIdentity(Long id, String email, String fullName, String status,
            List<String> roles, Long version) {
        static UserIdentity from(AppUser user) {
            return new UserIdentity(user.getId(), user.getEmail(), user.getFullName(),
                    user.getStatus().name(),
                    user.getRoleAssignments().stream()
                            .map(role -> role.getRole().getCode().name()).sorted().toList(),
                    user.getVersion());
        }
    }
}
