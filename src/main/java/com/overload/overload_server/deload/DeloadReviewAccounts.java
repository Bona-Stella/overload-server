package com.overload.overload_server.deload;

import com.overload.overload_server.account.InternalTestAccount;
import com.overload.overload_server.account.PublicDemoAccount;

import java.util.UUID;

final class DeloadReviewAccounts {
    private DeloadReviewAccounts() { }

    static boolean contains(UUID owner) {
        return InternalTestAccount.is(owner) || PublicDemoAccount.is(owner);
    }
}
