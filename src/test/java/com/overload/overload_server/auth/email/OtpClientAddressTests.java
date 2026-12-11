package com.overload.overload_server.auth.email;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OtpClientAddressTests {
	@Test
	void acceptsOnlyOneLiteralFromAnExplicitlyTrustedTransportPeer() {
		var address = new OtpClientAddress("192.0.2.10, 2001:db8::10");
		var request = new MockHttpServletRequest();
		request.setRemoteAddr("192.0.2.11");
		request.addHeader(OtpClientAddress.HEADER, "198.51.100.5");
		request.addHeader("CF-Connecting-IP", "198.51.100.6");
		request.addHeader("X-Forwarded-For", "198.51.100.7");
		assertThat(address.resolve(request)).isEqualTo("192.0.2.11");
		request.setRemoteAddr("192.0.2.10");
		assertThat(address.resolve(request)).isEqualTo("198.51.100.5");
		request.addHeader(OtpClientAddress.HEADER, "198.51.100.8");
		assertThat(address.resolve(request)).isEqualTo("192.0.2.10");
		request.removeHeader(OtpClientAddress.HEADER);
		request.addHeader(OtpClientAddress.HEADER, "198.51.100.5, 198.51.100.8");
		assertThat(address.resolve(request)).isEqualTo("192.0.2.10");
		request.removeHeader(OtpClientAddress.HEADER);
		request.setRemoteAddr("2001:db8:0:0:0:0:0:10");
		request.addHeader(OtpClientAddress.HEADER, "::ffff:198.51.100.5");
		assertThat(address.resolve(request)).isEqualTo("198.51.100.5");
		assertThatThrownBy(() -> new OtpClientAddress("proxy.example.test")).isInstanceOf(IllegalArgumentException.class);
	}
}
