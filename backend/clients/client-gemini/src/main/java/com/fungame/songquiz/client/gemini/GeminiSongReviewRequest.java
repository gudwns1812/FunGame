package com.fungame.songquiz.client.gemini;

import java.util.List;

public record GeminiSongReviewRequest(
        String title,
        String singer,
        List<String> currentAnswers,
        String currentHint,
        String targetField,
        String reportDetail
) {

    public GeminiSongReviewRequest {
        currentAnswers = currentAnswers == null ? List.of() : List.copyOf(currentAnswers);
    }
}
