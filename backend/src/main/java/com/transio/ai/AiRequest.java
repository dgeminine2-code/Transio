package com.transio.ai;

import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

public sealed interface AiRequest {
    UUID requestId();

    record Translation(UUID requestId, String sourceLanguage, String targetLanguage,
                       List<AiSegment> segments) implements AiRequest {
        public Translation {
            Objects.requireNonNull(requestId, "Request ID is required");
            sourceLanguage = language(sourceLanguage);
            targetLanguage = language(targetLanguage);
            segments = List.copyOf(segments);
            var ids = new HashSet<UUID>();
            if (sourceLanguage.equals(targetLanguage) || segments.isEmpty() || segments.size() > 32
                    || characters(segments) > 16_000 || !segments.stream().allMatch(segment -> ids.add(segment.id()))) {
                throw new IllegalArgumentException("Invalid language pair, segment IDs or translation batch size");
            }
        }

        long characterCount() {
            return characters(segments);
        }
    }

    /** One PCM16 little-endian, 16 kHz mono chunk. Capture and session assembly belong to Live. */
    record Speech(UUID requestId, byte[] pcm16, String languageHint) implements AiRequest {
        public Speech {
            Objects.requireNonNull(requestId, "Request ID is required");
            if (pcm16 == null || pcm16.length == 0 || pcm16.length > 640_000 || pcm16.length % 2 != 0) {
                throw new IllegalArgumentException("Expected 1 to 320000 mono PCM16 samples");
            }
            pcm16 = pcm16.clone();
            languageHint = languageHint == null ? null : language(languageHint);
        }

        @Override
        public byte[] pcm16() {
            return pcm16.clone();
        }

        public Duration duration() {
            return Duration.ofNanos(pcm16.length / 2L * 62_500);
        }
    }

    enum ImageFormat { PNG, JPEG }

    /** One decoded or validated page image supplied by the calling document module. */
    record Ocr(UUID requestId, byte[] image, ImageFormat format, String languageHint) implements AiRequest {
        public Ocr {
            Objects.requireNonNull(requestId, "Request ID is required");
            Objects.requireNonNull(format, "Image format is required");
            if (image == null || image.length == 0 || image.length > 8 * 1024 * 1024) {
                throw new IllegalArgumentException("Expected a page image of at most 8 MiB");
            }
            image = image.clone();
            languageHint = languageHint == null ? null : language(languageHint);
        }

        @Override
        public byte[] image() {
            return image.clone();
        }
    }

    private static long characters(List<AiSegment> segments) {
        return segments.stream().map(AiSegment::text).mapToLong(text -> text.codePointCount(0, text.length())).sum();
    }

    private static String language(String tag) {
        if (tag == null || tag.isBlank() || tag.length() > 63) {
            throw new IllegalArgumentException("Invalid language tag");
        }
        try {
            var locale = new Locale.Builder().setLanguageTag(tag).build();
            if (!locale.getLanguage().isEmpty()) {
                return locale.toLanguageTag();
            }
        } catch (java.util.IllformedLocaleException ignored) {
            // Avoid including request data in the error message.
        }
        throw new IllegalArgumentException("Invalid language tag");
    }
}
