package com.fungame.songquiz.client.gemini;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class GeminiSongReviewerTest {

    private static final String API_KEY = "test-key";
    private static final String MODEL = "gemini-test";
    private static final String ENDPOINT =
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-test:generateContent";
    private static final GeminiSongReviewRequest HINT_REQUEST = new GeminiSongReviewRequest(
            "밤양갱", "비비", List.of("밤양갱"), "ㅂㅇㄱㅋ", "HINT", "초성이 한 글자 더 붙어 있어요");

    private RestClient.Builder builder;
    private MockRestServiceServer server;

    @BeforeEach
    void setUp() {
        builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
    }

    @Test
    @DisplayName("곡 정보와 신고 내용을 JSON 스키마 고정 요청으로 보내고 수정안을 파싱한다.")
    void reviewsAndParsesSuggestion() {
        String body = """
                {"needsFix":true,"reason":"밤양갱의 초성은 ㅂㅇㄱ입니다.","hint":"ㅂㅇㄱ","answers":["밤양갱"]}
                """;
        server.expect(requestTo(ENDPOINT))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("x-goog-api-key", API_KEY))
                .andExpect(jsonPath("$.generationConfig.responseMimeType").value("application/json"))
                .andExpect(jsonPath("$.generationConfig.responseSchema.type").value("OBJECT"))
                .andExpect(jsonPath("$.contents[0].parts[0].text").value(allOf(
                        containsString("밤양갱"),
                        containsString("ㅂㅇㄱㅋ"),
                        containsString("초성이 한 글자 더 붙어 있어요"))))
                .andRespond(withSuccess(geminiResponse(body), MediaType.APPLICATION_JSON));

        Optional<GeminiSongReview> result = reviewer(API_KEY).review(HINT_REQUEST);

        assertThat(result).contains(new GeminiSongReview(
                true, "밤양갱의 초성은 ㅂㅇㄱ입니다.", "ㅂㅇㄱ", List.of("밤양갱")));
        server.verify();
    }

    @Test
    @DisplayName("수정 불필요 응답을 그대로 파싱한다.")
    void parsesNoFixNeeded() {
        String body = """
                {"needsFix":false,"reason":"현재 초성 힌트가 정확합니다.","hint":"ㅂㅇㄱ","answers":[]}
                """;
        server.expect(requestTo(ENDPOINT))
                .andRespond(withSuccess(geminiResponse(body), MediaType.APPLICATION_JSON));

        Optional<GeminiSongReview> result = reviewer(API_KEY).review(HINT_REQUEST);

        assertThat(result).contains(new GeminiSongReview(
                false, "현재 초성 힌트가 정확합니다.", "ㅂㅇㄱ", List.of()));
    }

    @Test
    @DisplayName("API 키가 없으면 요청하지 않고 빈 결과다.")
    void skipsWithoutApiKey() {
        GeminiSongReviewer reviewer = reviewer("");

        assertThat(reviewer.isConfigured()).isFalse();
        assertThat(reviewer.review(HINT_REQUEST)).isEmpty();
        server.verify();
    }

    @Test
    @DisplayName("한도 초과 · 서버 오류 · 깨진 JSON 이면 빈 결과다.")
    void emptyWhenFailed() {
        server.expect(requestTo(ENDPOINT)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        server.expect(requestTo(ENDPOINT)).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        server.expect(requestTo(ENDPOINT))
                .andRespond(withSuccess(geminiResponse("not-json"), MediaType.APPLICATION_JSON));

        assertThat(reviewer(API_KEY).review(HINT_REQUEST)).isEmpty();
        assertThat(reviewer(API_KEY).review(HINT_REQUEST)).isEmpty();
        assertThat(reviewer(API_KEY).review(HINT_REQUEST)).isEmpty();
    }

    private GeminiSongReviewer reviewer(String apiKey) {
        return new GeminiSongReviewer(builder.build(), apiKey, MODEL);
    }

    private static String geminiResponse(String text) {
        String escaped = text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
        return "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"" + escaped + "\"}],\"role\":\"model\"}}]}";
    }
}
