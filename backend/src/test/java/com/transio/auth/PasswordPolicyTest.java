package com.transio.auth;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PasswordPolicyTest {
    @Test
    void enforcesUtf8ByteLimitWithoutTruncatingAndRequiresTwelveCodePoints() {
        assertTrue(PasswordPolicy.suitableForRegistration("ứ".repeat(24)));
        assertFalse(PasswordPolicy.suitableForRegistration("ứ".repeat(25)));
        assertFalse(PasswordPolicy.suitableForRegistration("😀".repeat(11)));
        assertFalse(PasswordPolicy.suitableForRegistration(" ".repeat(12)));
        assertFalse(PasswordPolicy.fitsBcrypt("valid prefix" + (char) 0));
        assertFalse(PasswordPolicy.fitsBcrypt(String.valueOf((char) 0xd800)));
    }
}
