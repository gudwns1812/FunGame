package com.fungame.songquiz.domain.quiz;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SongAnswerNormalizerTest {

    @Test
    @DisplayName("정답 목록은 원본 제목을 보존하고 띄어쓰기 · 꾸밈 문장부호를 제거해 소문자로 정규화한다.")
    void normalizesAnswersAndPreservesTitle() {
        List<String> normalized = SongAnswerNormalizer.normalizeForStorage(
                "HOME SWEET HOME",
                List.of("Home Sweet Home", "홈 스윗 홈", "홈스위트홈", "홈스윗홈"));

        assertThat(normalized).containsExactly("HOME SWEET HOME", "homesweethome", "홈스윗홈", "홈스위트홈");
    }

    @Test
    @DisplayName("읽히는 기호가 든 후보는 기호를 지우면 뜻이 바뀌므로 제외하고 원본 제목은 유지한다.")
    void dropsCandidatesWithReadableSymbols() {
        List<String> normalized = SongAnswerNormalizer.normalizeForStorage(
                "0+0",
                List.of("0+0", "영 더하기 영", "공더하기공"));

        assertThat(normalized).containsExactly("0+0", "영더하기영", "공더하기공");
    }

    @Test
    @DisplayName("쉼표로 이어 저장한 길이가 255자를 넘는 후보는 잘라낸다.")
    void enforcesMaxStoredLength() {
        String longAlias = "가".repeat(200);
        List<String> normalized = SongAnswerNormalizer.normalizeForStorage(
                "밤양갱",
                List.of(longAlias, "나".repeat(100)));

        assertThat(normalized).containsExactly("밤양갱", longAlias);
        assertThat(String.join(",", normalized).length()).isLessThanOrEqualTo(255);
    }

    @Test
    @DisplayName("초성 힌트는 공백을 제거하고 한글 음절이 섞여 있으면 초성으로 바꾼다.")
    void normalizesHangulHint() {
        assertThat(SongAnswerNormalizer.normalizeHint("ㅂ ㅇ ㄱ")).contains("ㅂㅇㄱ");
        assertThat(SongAnswerNormalizer.normalizeHint("밤양갱")).contains("ㅂㅇㄱ");
        assertThat(SongAnswerNormalizer.normalizeHint("ㅎㅅㅇㅎ 2")).contains("ㅎㅅㅇㅎ2");
    }

    @Test
    @DisplayName("빈 문자열이나 영문자가 섞이거나 한글 초성이 하나도 없는 힌트는 거절한다.")
    void rejectsInvalidHints() {
        assertThat(SongAnswerNormalizer.normalizeHint(null)).isEmpty();
        assertThat(SongAnswerNormalizer.normalizeHint("   ")).isEmpty();
        assertThat(SongAnswerNormalizer.normalizeHint("Whiplash")).isEmpty();
        assertThat(SongAnswerNormalizer.normalizeHint("ㅂㅇa")).isEmpty();
        assertThat(SongAnswerNormalizer.normalizeHint("1234")).isEmpty();
    }
}
