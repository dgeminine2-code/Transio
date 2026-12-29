package com.transio.user;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class UserPreferencesTest {
    @Test
    void fillsDefaultsAndCanonicalizesLanguageTags() {
        var preferences = new UserPreferences("EN-us", "vi", null, null, null);
        assertEquals("en-US", preferences.defaultSourceLanguage());
        assertEquals("vi", preferences.defaultTargetLanguage());
        assertNull(preferences.interfaceLanguage());
        assertEquals(UserPreferences.Theme.SYSTEM, preferences.theme());
        assertEquals(new UserPreferences.LiveMeetingBox(true, false, 100), preferences.liveMeetingBox());
    }

    @Test
    void rejectsEquivalentPairAndUnspecifiedLanguage() {
        assertThrows(IllegalArgumentException.class, () -> new UserPreferences("en-US", "EN-us", null, null, null));
        assertThrows(IllegalArgumentException.class, () -> new UserPreferences(null, null, "und", null, null));
    }
}
