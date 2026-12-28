package com.overload.overload_server.account;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
class AccountIdentityRepository {
	private final JdbcTemplate jdbc;
	AccountIdentityRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

	List<AccountIdentityService.Summary> list(UUID owner) {
		return jdbc.query("SELECT id, provider FROM auth_identities WHERE user_id = ? ORDER BY provider, id",
				(row, index) -> new AccountIdentityService.Summary(row.getObject(1, UUID.class), row.getString(2)), owner);
	}
}
