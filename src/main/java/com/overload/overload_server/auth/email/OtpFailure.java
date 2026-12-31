package com.overload.overload_server.auth.email;

final class OtpFailure extends RuntimeException {

	final int status;
	final String code;
	final long retryAfter;
	final OtpRequestWait requestWait;
	final String reason;

	OtpFailure(int status, String code) {
		this(status, code, 0);
	}

	OtpFailure(int status, String code, long retryAfter) {
		this(status, code, retryAfter, null, null);
	}

	OtpFailure(int status, String code, OtpRequestWait requestWait) {
		this(status, code, EmailOtpRepository.secondsUntil(requestWait.checkedAt(), requestWait.retryAt()), requestWait, null);
	}

	OtpFailure(com.overload.overload_server.account.AccountProvisioningService.AccountSuspended suspended) {
		this(403, "ACCOUNT_SUSPENDED", 0, null, suspended.reason());
	}

	private OtpFailure(int status, String code, long retryAfter, OtpRequestWait requestWait, String reason) {
		super(code);
		this.status = status;
		this.code = code;
		this.retryAfter = retryAfter;
		this.requestWait = requestWait;
		this.reason = reason;
	}

}
