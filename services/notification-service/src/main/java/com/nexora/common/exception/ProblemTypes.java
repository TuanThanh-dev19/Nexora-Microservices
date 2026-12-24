package com.nexora.common.exception;

import java.net.URI;

public final class ProblemTypes {

    public static final URI VALIDATION_FAILED = type("validation-failed");
    public static final URI RESOURCE_NOT_FOUND = type("resource-not-found");
    public static final URI UNAUTHENTICATED = type("unauthenticated");
    public static final URI ACCESS_DENIED = type("access-denied");
    public static final URI INVALID_PAGINATION = type("invalid-pagination");
    public static final URI DEPENDENCY_UNAVAILABLE = type("dependency-unavailable");

    private static final String BASE_URI = "https://nexora.app/problems/";

    private ProblemTypes() {
    }

    private static URI type(String slug) {
        return URI.create(BASE_URI + slug);
    }
}
