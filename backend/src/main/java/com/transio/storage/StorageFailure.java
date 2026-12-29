package com.transio.storage;

public final class StorageFailure extends RuntimeException {
    public enum Code { INVALID_NAME, INVALID_CONTENT, UNSUPPORTED_TYPE, TOO_LARGE, NOT_FOUND, ATTACHED, UNAVAILABLE }

    private final Code code;

    StorageFailure(Code code) {
        super(code.name());
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
