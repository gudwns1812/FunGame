package com.fungame.songquiz.domain.report;

import java.util.Set;

public record ReportAutoFixClaim(
        boolean claimed,
        Long autoFixId,
        ReportAutoFixSongTarget songTarget,
        Set<String> excludedVideoIds,
        ReportAutoFixOutcome skippedOutcome
) {

    public static ReportAutoFixClaim claimed(Long autoFixId, ReportAutoFixSongTarget songTarget,
                                             Set<String> excludedVideoIds) {
        return new ReportAutoFixClaim(true, autoFixId, songTarget, Set.copyOf(excludedVideoIds), null);
    }

    public static ReportAutoFixClaim skipped(ReportAutoFixOutcome skippedOutcome) {
        return new ReportAutoFixClaim(false, skippedOutcome.autoFixId(), null, Set.of(), skippedOutcome);
    }
}
