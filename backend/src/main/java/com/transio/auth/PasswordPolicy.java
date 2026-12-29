package com.transio.auth;

import java.nio.charset.StandardCharsets;

final class PasswordPolicy {
    private PasswordPolicy() {}

    static boolean fitsBcrypt(String password) {
        return password != null && password.indexOf(0) < 0 && StandardCharsets.UTF_8.newEncoder().canEncode(password)
                && password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }

    static boolean suitableForRegistration(String password) {
        return fitsBcrypt(password) && !password.isBlank() && password.codePointCount(0, password.length()) >= 12;
    }
}
