package com.overload.overload_server.auth.email;

import com.overload.overload_server.security.DeviceAgent;
import jakarta.servlet.http.HttpServletRequest;

public record AuthEmailRequest(String ip, DeviceAgent device) {
	static AuthEmailRequest from(HttpServletRequest request, String ip) {
		return new AuthEmailRequest(ip, DeviceAgent.from(request.getHeader("User-Agent")));
	}

	@Override public String toString() { return "AuthEmailRequest[redacted]"; }
}
