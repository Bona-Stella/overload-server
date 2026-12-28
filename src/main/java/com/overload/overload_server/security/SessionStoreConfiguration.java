package com.overload.overload_server.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.session.config.SessionRepositoryCustomizer;
import org.springframework.session.jdbc.JdbcIndexedSessionRepository;

@Configuration(proxyBeanMethods = false)
class SessionStoreConfiguration {

	static final int STORED_WITHIN_SECONDS = 59;

	/**
	 * Every request moves the access time and, for a login, shortens the interval by the same amount, so the stored expiry
	 * stays where it was. Store that at most once a minute. A new ID, another account, an earlier expiry or a clearly
	 * later one is always stored at once.
	 */
	@Bean
	SessionRepositoryCustomizer<JdbcIndexedSessionRepository> storesUnchangedSessionsOncePerMinute() {
		return sessions -> sessions.setUpdateSessionQuery("""
				UPDATE spring_session s SET session_id = n.session_id, last_access_time = n.last_access_time,
					max_inactive_interval = n.max_inactive_interval, expiry_time = n.expiry_time, principal_name = n.principal_name
				FROM (SELECT CAST(? AS text) AS session_id, CAST(? AS bigint) AS last_access_time,
					CAST(? AS integer) AS max_inactive_interval, CAST(? AS bigint) AS expiry_time,
					CAST(? AS text) AS principal_name, CAST(? AS text) AS primary_id) n
				WHERE s.primary_id = n.primary_id
					AND (s.session_id <> n.session_id OR s.principal_name IS DISTINCT FROM n.principal_name
						OR n.last_access_time - s.last_access_time NOT BETWEEN 0 AND %1$d
						OR n.expiry_time - s.expiry_time NOT BETWEEN -2000 AND %1$d)
				""".formatted(STORED_WITHIN_SECONDS * 1000));
	}

}
