package com.transio.ai;

import java.util.List;
import java.util.Objects;

public sealed interface AiResponse {
    record Translation(List<AiSegment> segments) implements AiResponse {
        public Translation {
            segments = List.copyOf(segments);
        }
    }

    record Transcript(String text) implements AiResponse {
        public Transcript {
            Objects.requireNonNull(text);
        }

        @Override
        public String toString() {
            return "Transcript[redacted]";
        }
    }

    record ExtractedText(String text) implements AiResponse {
        public ExtractedText {
            Objects.requireNonNull(text);
        }

        @Override
        public String toString() {
            return "ExtractedText[redacted]";
        }
    }
}
