package com.nexora.common.exception;

import java.util.Map;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import com.nexora.identity.IdentityClient.IdentityUnavailableException;

import jakarta.servlet.http.HttpServletRequest;

@RestControllerAdvice
public class GlobalExceptionHandler {
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ProblemDetail invalidParameter(MethodArgumentTypeMismatchException failure, HttpServletRequest request) {
        var problem = ApiProblemDetails.create(HttpStatus.BAD_REQUEST, ProblemTypes.VALIDATION_FAILED,
                "Validation failed", "One or more request parameters are invalid.", request);
        problem.setProperty("fieldErrors", Map.of(failure.getName(), "Invalid parameter value."));
        return problem;
    }

    @ExceptionHandler(InvalidPaginationException.class)
    ProblemDetail invalidPagination(InvalidPaginationException failure, HttpServletRequest request) {
        return ApiProblemDetails.create(HttpStatus.BAD_REQUEST, ProblemTypes.INVALID_PAGINATION,
                "Invalid pagination", failure.getMessage(), request);
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    ProblemDetail notFound(ResourceNotFoundException failure, HttpServletRequest request) {
        return ApiProblemDetails.create(HttpStatus.NOT_FOUND, ProblemTypes.RESOURCE_NOT_FOUND,
                "Resource not found", failure.getMessage(), request);
    }

    @ExceptionHandler(AuthenticationException.class)
    ProblemDetail unauthorized(HttpServletRequest request) {
        return ApiProblemDetails.create(HttpStatus.UNAUTHORIZED, ProblemTypes.UNAUTHENTICATED,
                "Authentication required", "Authentication is required to access this resource.", request);
    }

    @ExceptionHandler({IdentityUnavailableException.class, DataAccessException.class})
    ProblemDetail unavailable(HttpServletRequest request) {
        return ApiProblemDetails.create(HttpStatus.SERVICE_UNAVAILABLE, ProblemTypes.DEPENDENCY_UNAVAILABLE,
                "Dependency unavailable", "Notifications are temporarily unavailable.", request);
    }
}
