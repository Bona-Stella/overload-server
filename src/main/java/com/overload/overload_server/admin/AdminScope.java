package com.overload.overload_server.admin;

import jakarta.servlet.http.HttpServletRequest;

public final class AdminScope {
    public static final String PREFIX = "/api/v1/admin";
    private AdminScope() {}

    public static boolean isAdmin(HttpServletRequest request) {
        return request.getRequestURI().startsWith(request.getContextPath() + PREFIX + "/");
    }
}
