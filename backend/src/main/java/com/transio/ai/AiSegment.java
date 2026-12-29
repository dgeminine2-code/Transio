package com.transio.ai;

import java.util.Objects;
import java.util.UUID;

public record AiSegment(UUID id, String text) {
    public AiSegment {
        Objects.requireNonNull(id, "Segment ID is required");
        if (text == null || text.isBlank() || text.codePointCount(0, text.length()) > 16_000) {
            throw new IllegalArgumentException("Segment must contain between 1 and 16000 code points");
        }
    }

    @Override
    public String toString() {
        return "AiSegment[id=" + id + "]";
    }
}
