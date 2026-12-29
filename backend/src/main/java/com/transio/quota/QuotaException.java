package com.transio.quota;

public final class QuotaException extends RuntimeException {
    public enum Code { QUOTA_EXCEEDED, BUDGET_EXCEEDED, PAID_DISABLED, UNKNOWN_PRICING, UNKNOWN_USAGE, DUPLICATE_OPERATION, INVALID_RESERVATION }

    private final Code code;

    QuotaException(Code code) {
        super(code.name());
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
