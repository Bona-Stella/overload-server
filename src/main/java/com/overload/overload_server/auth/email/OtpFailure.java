package com.overload.overload_server.auth.email;

final class OtpFailure extends RuntimeException {

	final int status;
	final String code;
	final long retryAfter;
	final OtpRequestWait requestWait;

	OtpFailure(int status, String code) {
		this(status, code, 0);
	}

	OtpFailure(int status, String code, long retryAfter) {
		this(status, code, retryAfter, null);
	}

	OtpFailure(int status, String code, OtpRequestWait requestWait) {
		this(status, code, EmailOtpRepository.secondsUntil(requestWait.checkedAt(), requestWait.retryAt()), requestWait);
	}

	private OtpFailure(int status, String code, long retryAfter, OtpRequestWait requestWait) {
		super(code);
		this.status = status;
		this.code = code;
		this.retryAfter = retryAfter;
		this.requestWait = requestWait;
	}

}
