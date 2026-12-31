package com.overload.overload_server.http;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;
import com.overload.overload_server.observability.OperationalLog;
import org.slf4j.event.Level;
import jakarta.servlet.DispatcherType;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeFormatter;
import java.util.Set;
import java.util.UUID;

/** Correlates servlet dispatches without reading credentials, URLs or response bodies. */
public final class RequestIdFilter extends OncePerRequestFilter {

	public static final String HEADER = "X-Request-ID";
	public static final String ATTRIBUTE = RequestIdFilter.class.getName() + ".requestId";
	public static final String MDC_KEY = "requestId";
	private static final String PROXY_MDC = "proxyRequestId";
	private static final String START = ATTRIBUTE + ".started";
	private static final String ROUTE = ATTRIBUTE + ".route";
	private static final String PENDING_ERROR = ATTRIBUTE + ".pendingError";
	private static final String UNHANDLED = ATTRIBUTE + ".unhandled";
	private static final Set<String> METHODS = Set.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "HEAD");
	private static final DateTimeFormatter UTC = new DateTimeFormatterBuilder().appendInstant(3).toFormatter();
	private static final Logger log = LoggerFactory.getLogger(RequestIdFilter.class);
	private final byte[] proxyKey;

	public RequestIdFilter() { this(""); }

	public RequestIdFilter(String proxyKey) {
		this.proxyKey = proxyKey.getBytes(StandardCharsets.UTF_8);
	}

	private record Started(Instant timestamp, long nanos) { }

	@Override
	protected boolean shouldNotFilterErrorDispatch() {
		return false;
	}

	@Override
	protected void doFilterNestedErrorDispatch(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		// Some containers start ERROR before the original REQUEST filter has unwound.
		doFilterInternal(request, response, chain);
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		var id = request.getAttribute(ATTRIBUTE) instanceof UUID existing ? existing : UUID.randomUUID();
		request.setAttribute(ATTRIBUTE, id);
		var started = request.getAttribute(START) instanceof Started existing ? existing : new Started(Instant.now(), System.nanoTime());
		request.setAttribute(START, started);
		var previous = MDC.get(MDC_KEY);
		var previousProxy = MDC.get(PROXY_MDC);
		MDC.put(MDC_KEY, id.toString());
		String trustedProxy = proxyId(request);
		if (trustedProxy == null) MDC.remove(PROXY_MDC); else MDC.put(PROXY_MDC, trustedProxy);
		boolean returned = false;
		try {
			chain.doFilter(request, new IdentifiedResponse(response, id.toString(), request));
			returned = true;
		} catch (ServletException | IOException | RuntimeException failure) {
			if (request.getAttribute(UNHANDLED) == null && !clientDisconnected(failure)) {
				request.setAttribute(UNHANDLED, Boolean.TRUE);
				// Spring wraps every controller failure in the same ServletException. Record the actual one.
				OperationalLog.failure("http", "http.request.unhandled", "UNHANDLED",
						failure instanceof ServletException && failure.getCause() != null ? failure.getCause() : failure);
			}
			throw failure;
		} finally {
			try {
				logDispatch(request, response, started, id, returned);
			} finally {
				restore(MDC_KEY, previous);
				restore(PROXY_MDC, previousProxy);
			}
		}
	}

	private void logDispatch(HttpServletRequest request, HttpServletResponse response, Started started, UUID id, boolean returned) {
		boolean error = request.getDispatcherType() == DispatcherType.ERROR;
		boolean representative = error || returned && request.getAttribute(PENDING_ERROR) == null && !request.isAsyncStarted();
		String method = METHODS.contains(request.getMethod()) ? request.getMethod() : "OTHER";
		String route = route(request, error);
		String outcome = returned ? "RETURNED" : "THREW";
		long elapsed = (System.nanoTime() - started.nanos()) / 1_000_000;
		var event = OperationalLog.event(log, Level.INFO, "access", "http",
						representative ? "http.request.terminated" : "http.dispatch.terminated", outcome)
				.addKeyValue("method", method).addKeyValue("route", route).addKeyValue("status", response.getStatus())
				.addKeyValue("dispatcher", request.getDispatcherType().name()).addKeyValue("representative", representative)
				.addKeyValue("startedAt", UTC.format(started.timestamp())).addKeyValue("durationMs", elapsed);
		String version = request.getHeader("X-App-Version");
		if (version != null && version.length() <= 32 && version.matches("\\d+\\.\\d+\\.\\d+")) event.addKeyValue("appVersion", version);
		event.log("HTTP dispatch ended requestId={} dispatcher={} status={} outcome={} durationMs={}",
				id, request.getDispatcherType(), response.getStatus(), outcome, elapsed);
	}

	private static String route(HttpServletRequest request, boolean error) {
		if (error && request.getAttribute(ROUTE) instanceof String original) return original;
		Object matching = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
		String pattern = matching == null ? "" : matching.toString();
		if (!pattern.equals("/error") && pattern.matches("/[a-zA-Z0-9/_{}.*-]{0,159}")) {
			request.setAttribute(ROUTE, pattern);
			return pattern;
		}
		String path = request.getRequestURI().substring(request.getContextPath().length());
		if (path.equals("/api/v1/diagnostics/client")) return path;
		if (path.startsWith("/oauth2/") || path.startsWith("/login/oauth2/") || path.startsWith("/auth/google/")) return "/oauth2/{flow}";
		return path.startsWith("/api/") ? "/api/{unmapped}" : "/{unmapped}";
	}

	private String proxyId(HttpServletRequest request) {
		String supplied = request.getHeader("X-Overload-Proxy-Key");
		if (proxyKey.length < 32 || supplied == null || supplied.length() != proxyKey.length
				|| !MessageDigest.isEqual(proxyKey, supplied.getBytes(StandardCharsets.UTF_8))) return null;
		String id = request.getHeader("X-Overload-Review-Request");
		return OperationalLog.id(id) ? id : null;
	}

	private static void restore(String key, String value) {
		if (value == null) MDC.remove(key); else MDC.put(key, value);
	}

	private static boolean clientDisconnected(Throwable failure) {
		for (int depth = 0; failure != null && depth < 8; depth++, failure = failure.getCause()) {
			if (Set.of("ClientAbortException", "AsyncRequestNotUsableException", "EOFException").contains(failure.getClass().getSimpleName())) return true;
		}
		return false;
	}

	private static final class IdentifiedResponse extends HttpServletResponseWrapper {
		private final String id;
		private final HttpServletRequest request;

		IdentifiedResponse(HttpServletResponse response, String id, HttpServletRequest request) {
			super(response);
			this.id = id;
			this.request = request;
			super.setHeader(HEADER, id);
		}

		@Override
		public void sendError(int status) throws IOException {
			request.setAttribute(PENDING_ERROR, Boolean.TRUE);
			super.sendError(status);
		}

		@Override
		public void sendError(int status, String message) throws IOException {
			request.setAttribute(PENDING_ERROR, Boolean.TRUE);
			super.sendError(status, message);
		}

		@Override
		public void reset() {
			super.reset();
			super.setHeader(HEADER, id);
		}

		@Override
		public void setHeader(String name, String value) {
			super.setHeader(name, HEADER.equalsIgnoreCase(name) ? id : value);
		}

		@Override
		public void addHeader(String name, String value) {
			if (HEADER.equalsIgnoreCase(name)) {
				super.setHeader(HEADER, id);
			} else {
				super.addHeader(name, value);
			}
		}

		@Override
		public void setIntHeader(String name, int value) {
			if (HEADER.equalsIgnoreCase(name)) {
				super.setHeader(HEADER, id);
			} else {
				super.setIntHeader(name, value);
			}
		}

		@Override
		public void addIntHeader(String name, int value) {
			if (HEADER.equalsIgnoreCase(name)) {
				super.setHeader(HEADER, id);
			} else {
				super.addIntHeader(name, value);
			}
		}
	}
}
