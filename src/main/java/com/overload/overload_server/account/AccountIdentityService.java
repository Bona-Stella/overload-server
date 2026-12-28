package com.overload.overload_server.account;

import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/** Owner must come from the authenticated server principal; this service never links or provisions identities. */
@Service
public class AccountIdentityService {
	private final AccountIdentityRepository repository;
	AccountIdentityService(AccountIdentityRepository repository) { this.repository = repository; }

	public List<Summary> list(UUID owner) { return repository.list(owner); }

	public record Summary(UUID id, String provider) {
		@Override public String toString() { return "IdentitySummary[redacted]"; }
	}
}
