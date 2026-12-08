package com.overload.overload_server.account;

import java.util.UUID;

/** Reserved identity for the internal review account. */
public final class InternalTestAccount {
    public static final String EMAIL = "developer@overload.test";
    public static final UUID ID = UUID.fromString("3c395d21-a451-47af-88fe-6951aaa4c5d7");

    private InternalTestAccount() { }

    public static boolean is(UUID owner) { return ID.equals(owner); }
}
