package com.overload.overload_server.admin;

public final class AdminFailure extends RuntimeException {
    private final int status;
    public AdminFailure(int status, String code) {
        super(code);
        this.status = status;
    }
    public int status() { return status; }
    public String code() { return getMessage(); }
}
