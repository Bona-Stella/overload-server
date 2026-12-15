package com.overload.overload_server.auth.email;

import java.time.Instant;

record OtpRequestWait(String kind, Instant retryAt, Instant checkedAt) { }
