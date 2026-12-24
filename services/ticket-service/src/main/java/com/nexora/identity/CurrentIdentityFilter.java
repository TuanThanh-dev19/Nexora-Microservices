package com.nexora.identity;

import java.io.IOException;
import java.util.List;

import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexora.common.exception.ApiProblemDetails;
import com.nexora.common.exception.ProblemTypes;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

public class CurrentIdentityFilter extends OncePerRequestFilter {
    public static final String CURRENT_USER = "com.nexora.identity.currentUser";

    private final IdentityClient identity;
    private final ObjectMapper mapper;

    public CurrentIdentityFilter(IdentityClient identity, ObjectMapper mapper) {
        this.identity = identity;
        this.mapper = mapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken jwt)) {
            chain.doFilter(request, response);
            return;
        }
        try {
            long id = Long.parseLong(jwt.getToken().getSubject());
            IdentityClient.UserIdentity user = id > 0 ? identity.get(id) : null;
            if (user == null || !Long.valueOf(id).equals(user.id()) || !"ACTIVE".equals(user.status())) {
                problem(request, response, HttpStatus.UNAUTHORIZED, ProblemTypes.UNAUTHENTICATED,
                        "Authentication required", "Authentication is required to access this resource.");
                return;
            }
            List<SimpleGrantedAuthority> roles = user.roles().stream()
                    .map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList();
            SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt.getToken(), roles));
            request.setAttribute(CURRENT_USER, user);
        } catch (NumberFormatException invalidSubject) {
            problem(request, response, HttpStatus.UNAUTHORIZED, ProblemTypes.UNAUTHENTICATED,
                    "Authentication required", "Authentication is required to access this resource.");
            return;
        } catch (IdentityClient.IdentityUnavailableException unavailable) {
            problem(request, response, HttpStatus.SERVICE_UNAVAILABLE,
                    java.net.URI.create("https://nexora.app/problems/dependency-unavailable"),
                    "Dependency unavailable", "Identity service is temporarily unavailable.");
            return;
        }
        chain.doFilter(request, response);
    }

    private void problem(HttpServletRequest request, HttpServletResponse response, HttpStatus status,
            java.net.URI type, String title, String detail) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        mapper.writeValue(response.getOutputStream(),
                ApiProblemDetails.create(status, type, title, detail, request));
    }
}
