package com.fungame.songquiz.client.gemini;

import java.util.List;

public record GeminiSongReview(
        boolean needsFix,
        String reason,
        String hint,
        List<String> answers
) {

    public GeminiSongReview {
        answers = answers == null ? List.of() : List.copyOf(answers);
    }
}
