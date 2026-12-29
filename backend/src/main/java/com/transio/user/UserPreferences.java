package com.transio.user;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.Locale;

/** Preferences shared by web, desktop and backend modules. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record UserPreferences(
        @Size(max = 63) @Schema(example = "en") String defaultSourceLanguage,
        @Size(max = 63) @Schema(example = "vi") String defaultTargetLanguage,
        @Size(max = 63) @Schema(example = "vi-VN") String interfaceLanguage,
        @Schema(defaultValue = "SYSTEM") Theme theme,
        @Valid LiveMeetingBox liveMeetingBox) {

    public enum Theme { SYSTEM, LIGHT, DARK }

    public record LiveMeetingBox(
            @Schema(defaultValue = "true") Boolean alwaysOnTop,
            @Schema(defaultValue = "false") Boolean compactMode,
            @Min(1) @Max(100) @Schema(defaultValue = "100") Integer opacityPercent) {
        public LiveMeetingBox {
            alwaysOnTop = alwaysOnTop == null ? true : alwaysOnTop;
            compactMode = compactMode == null ? false : compactMode;
            opacityPercent = opacityPercent == null ? 100 : opacityPercent;
        }
    }

    public UserPreferences {
        defaultSourceLanguage = normalize(defaultSourceLanguage);
        defaultTargetLanguage = normalize(defaultTargetLanguage);
        interfaceLanguage = normalize(interfaceLanguage);
        if (defaultSourceLanguage != null && defaultSourceLanguage.equals(defaultTargetLanguage)) {
            throw new IllegalArgumentException("Source and target languages must differ");
        }
        theme = theme == null ? Theme.SYSTEM : theme;
        liveMeetingBox = liveMeetingBox == null ? new LiveMeetingBox(null, null, null) : liveMeetingBox;
    }

    static UserPreferences defaults() {
        return new UserPreferences(null, null, null, null, null);
    }

    private static String normalize(String tag) {
        if (tag == null) {
            return null;
        }
        if (tag.isBlank() || tag.length() > 63) {
            throw new IllegalArgumentException("Invalid language tag");
        }
        var locale = new Locale.Builder().setLanguageTag(tag).build();
        if (locale.getLanguage().isEmpty()) {
            throw new IllegalArgumentException("A language tag must identify a language");
        }
        return locale.toLanguageTag();
    }
}
