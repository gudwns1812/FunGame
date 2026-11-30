package com.fungame.songquiz.client.youtube;

public record YoutubeVideoStatus(
        String videoId,
        boolean publicVideo,
        boolean embeddable,
        boolean blockedInKr,
        boolean ageRestricted,
        long durationSeconds
) {

    public boolean isPlayableInKr() {
        return publicVideo && embeddable && !blockedInKr && !ageRestricted;
    }

    public boolean isSuitableSongReplacement(long minSeconds, long maxSeconds) {
        return isPlayableInKr() && durationSeconds >= minSeconds && durationSeconds <= maxSeconds;
    }

    public String unplayableReason() {
        if (!publicVideo) {
            return "비공개 또는 공개되지 않은 영상";
        }
        if (!embeddable) {
            return "외부 임베드 차단";
        }
        if (blockedInKr) {
            return "한국 지역 재생 제한";
        }
        if (ageRestricted) {
            return "연령 제한 영상";
        }

        return "정상 재생 가능";
    }
}
