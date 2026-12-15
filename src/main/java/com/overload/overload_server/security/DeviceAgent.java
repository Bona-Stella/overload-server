package com.overload.overload_server.security;

/** Recognized fields taken from the client-reported User-Agent. No raw header is retained. */
public record DeviceAgent(String os, String browser, String type, String browserMajor) {
	public static DeviceAgent from(String agent) {
		if (agent == null) return new DeviceAgent(null, null, null, null);
		String os = null, type = null;
		if (agent.contains("iPad")) { os = "iPadOS"; type = "TABLET"; }
		else if (agent.contains("iPhone") || agent.contains("iPod")) { os = "iOS"; type = "MOBILE"; }
		else if (agent.contains("Android")) { os = "Android"; type = agent.contains("Mobile") ? "MOBILE" : null; }
		else if (agent.contains("Windows NT")) { os = "Windows"; type = "DESKTOP"; }
		else if (agent.contains("CrOS")) { os = "ChromeOS"; type = "DESKTOP"; }
		else if (agent.contains("Macintosh")) { os = "macOS"; type = "DESKTOP"; }
		else if (agent.contains("X11") && agent.contains("Linux")) { os = "Linux"; type = "DESKTOP"; }

		String browser = null, token = null;
		if ((token = token(agent, "Edg/", "EdgiOS/", "EdgA/")) != null) browser = "Edge";
		else if ((token = token(agent, "SamsungBrowser/")) != null) browser = "Samsung Internet";
		else if ((token = token(agent, "OPR/")) != null) browser = "Opera";
		else if ((token = token(agent, "Firefox/", "FxiOS/")) != null) browser = "Firefox";
		else if ((token = token(agent, "Chrome/", "CriOS/")) != null) browser = "Chrome";
		else if (agent.contains("Safari/") && (token = token(agent, "Version/")) != null) browser = "Safari";
		return new DeviceAgent(os, browser, type, token == null ? null : major(agent, token));
	}

	private static String token(String agent, String... tokens) {
		for (var candidate : tokens) {
			if (agent.contains(candidate)) return candidate;
		}
		return null;
	}

	private static String major(String agent, String token) {
		int start = agent.indexOf(token) + token.length();
		int end = start;
		while (end < agent.length() && agent.charAt(end) >= '0' && agent.charAt(end) <= '9') end++;
		if (end == start || end - start > 4) return null;
		if (end < agent.length() && ". );".indexOf(agent.charAt(end)) < 0) return null;
		return agent.substring(start, end);
	}
}
