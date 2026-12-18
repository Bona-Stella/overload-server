package com.overload.overload_server.security;

import com.overload.overload_server.admin.AdminScope;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.session.web.http.CookieSerializer;
import java.util.List;

final class ScopedSessionCookies implements CookieSerializer {
    private final CookieSerializer user;
    private final CookieSerializer admin;

    ScopedSessionCookies(SessionPolicy policy, boolean secure) {
        user = new AbsoluteExpiryCookieSerializer(policy, secure, "SESSION", "/");
        admin = new AbsoluteExpiryCookieSerializer(policy, secure, "OVERLOAD_ADMIN_SESSION", AdminScope.PREFIX);
    }

    private CookieSerializer scope(HttpServletRequest request) {
        return AdminScope.isAdmin(request) ? admin : user;
    }

    @Override
    public List<String> readCookieValues(HttpServletRequest request) {
        return scope(request).readCookieValues(request);
    }

    @Override
    public void writeCookieValue(CookieValue value) {
        scope(value.getRequest()).writeCookieValue(value);
    }
}
