package com.fungame.songquiz.domain.report;

import java.util.List;

public record ReportAutoFixSongTarget(
        Long id,
        String title,
        String singer,
        String videoLink,
        String hint,
        List<String> answers
) {

    public ReportAutoFixSongTarget {
        answers = answers == null ? List.of() : List.copyOf(answers);
    }
}
