package com.overload.overload_server.auth.email;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

@Component
final class OtpClientAddress {
	static final String HEADER = "X-Overload-Client-IP";
	private final Set<InetAddress> trustedPeers;

	OtpClientAddress(@Value("${AUTH_TRUSTED_PROXY_IPS:}") String configuredPeers) {
		try {
			trustedPeers = configuredPeers.isBlank() ? Set.of() : Arrays.stream(configuredPeers.split(",", -1))
					.map(String::strip).map(OtpClientAddress::literal).collect(Collectors.toUnmodifiableSet());
		} catch (IllegalArgumentException invalid) {
			throw new IllegalArgumentException("Invalid AUTH_TRUSTED_PROXY_IPS");
		}
	}

	String resolve(HttpServletRequest request) {
		var remote = request.getRemoteAddr();
		int zone = remote.indexOf('%');
		var peer = literal(zone < 0 ? remote : remote.substring(0, zone));
		if (trustedPeers.contains(peer)) {
			var values = request.getHeaders(HEADER);
			if (values != null && values.hasMoreElements()) {
				var value = values.nextElement();
				if (!values.hasMoreElements()) {
					try {
						return literal(value).getHostAddress();
					} catch (IllegalArgumentException invalid) {
						// Share the peer's bucket when the trusted hop supplies an invalid address.
					}
				}
			}
		}
		return peer.getHostAddress();
	}

	private static InetAddress literal(String value) {
		if (value.indexOf('%') >= 0 || value.indexOf('[') >= 0 || value.indexOf(']') >= 0) {
			throw new IllegalArgumentException("Address must be an unscoped IP literal");
		}
		return InetAddress.ofLiteral(value);
	}
}
