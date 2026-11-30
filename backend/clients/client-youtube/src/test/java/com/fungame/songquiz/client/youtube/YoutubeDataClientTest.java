package com.fungame.songquiz.client.youtube;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class YoutubeDataClientTest {

    private static final String API_KEY = "yt-test-key";

    private RestClient.Builder builder;
    private MockRestServiceServer server;

    @BeforeEach
    void setUp() {
        builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
    }

    @Test
    @DisplayName("videos.list 응답에서 공개 · 임베드 · 지역차단 · 연령제한 · 길이를 파싱한다.")
    void fetchesVideoStatuses() {
        String body = """
                {
                  "items": [
                    {
                      "id": "playable001",
                      "status": { "privacyStatus": "public", "embeddable": true },
                      "contentDetails": { "duration": "PT3M25S" }
                    },
                    {
                      "id": "noembed0002",
                      "status": { "privacyStatus": "public", "embeddable": false },
                      "contentDetails": { "duration": "PT4M00S" }
                    },
                    {
                      "id": "blocked0003",
                      "status": { "privacyStatus": "public", "embeddable": true },
                      "contentDetails": {
                        "duration": "PT3M10S",
                        "regionRestriction": { "blocked": ["KR", "JP"] }
                      }
                    },
                    {
                      "id": "allowed0004",
                      "status": { "privacyStatus": "public", "embeddable": true },
                      "contentDetails": {
                        "duration": "PT3M10S",
                        "regionRestriction": { "allowed": ["US"] }
                      }
                    },
                    {
                      "id": "age00000005",
                      "status": { "privacyStatus": "public", "embeddable": true },
                      "contentDetails": {
                        "duration": "PT3M10S",
                        "contentRating": { "ytRating": "ytAgeRestricted" }
                      }
                    },
                    {
                      "id": "unlisted006",
                      "status": { "privacyStatus": "private", "embeddable": true },
                      "contentDetails": { "duration": "PT3M10S" }
                    }
                  ]
                }
                """;
        server.expect(requestTo(allOf(
                        containsString("https://www.googleapis.com/youtube/v3/videos"),
                        containsString("part=status,contentDetails"),
                        containsString("id=playable001,deleted0000"),
                        containsString("key=" + API_KEY))))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

        Optional<Map<String, YoutubeVideoStatus>> result = client(API_KEY)
                .fetchStatuses(List.of("playable001", "deleted0000"));

        assertThat(result).isPresent();
        Map<String, YoutubeVideoStatus> statuses = result.get();
        assertThat(statuses.get("playable001").isPlayableInKr()).isTrue();
        assertThat(statuses.get("playable001").durationSeconds()).isEqualTo(205);
        assertThat(statuses.get("playable001").isSuitableSongReplacement(60, 600)).isTrue();
        assertThat(statuses.get("noembed0002").isPlayableInKr()).isFalse();
        assertThat(statuses.get("blocked0003").isPlayableInKr()).isFalse();
        assertThat(statuses.get("allowed0004").isPlayableInKr()).isFalse();
        assertThat(statuses.get("age00000005").isPlayableInKr()).isFalse();
        assertThat(statuses.get("unlisted006").isPlayableInKr()).isFalse();
        assertThat(statuses).doesNotContainKey("deleted0000");
        server.verify();
    }

    @Test
    @DisplayName("allowed 목록에 KR 이 포함되면 한국에서 재생 가능하다.")
    void playableWhenKrIsInAllowedList() {
        String body = """
                {
                  "items": [
                    {
                      "id": "krAllowed01",
                      "status": { "privacyStatus": "public", "embeddable": true },
                      "contentDetails": {
                        "duration": "PT2M30S",
                        "regionRestriction": { "allowed": ["KR", "US"] }
                      }
                    }
                  ]
                }
                """;
        server.expect(requestTo(containsString("https://www.googleapis.com/youtube/v3/videos")))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

        YoutubeVideoStatus status = client(API_KEY).fetchStatuses(List.of("krAllowed01")).orElseThrow()
                .get("krAllowed01");

        assertThat(status.isPlayableInKr()).isTrue();
        assertThat(status.durationSeconds()).isEqualTo(150);
    }

    @Test
    @DisplayName("search.list 로 임베드 가능한 KR 후보 영상 ID 목록을 중복 없이 가져온다.")
    void searchesEmbeddableVideoIds() {
        String body = """
                {
                  "items": [
                    { "id": { "videoId": "cand0000001" } },
                    { "id": { "videoId": "cand0000002" } },
                    { "id": { "videoId": "cand0000001" } },
                    { "id": {} }
                  ]
                }
                """;
        server.expect(requestTo(allOf(
                        containsString("https://www.googleapis.com/youtube/v3/search"),
                        containsString("part=snippet"),
                        containsString("type=video"),
                        containsString("videoEmbeddable=true"),
                        containsString("regionCode=KR"),
                        containsString("maxResults=10"),
                        containsString("key=" + API_KEY))))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

        Optional<List<String>> result = client(API_KEY).searchEmbeddableVideoIds("Whiplash", "aespa", 10);

        assertThat(result).contains(List.of("cand0000001", "cand0000002"));
        server.verify();
    }

    @Test
    @DisplayName("API 키가 없으면 요청하지 않고 빈 결과를 돌려준다.")
    void skipsWithoutApiKey() {
        YoutubeDataClient client = client("");

        assertThat(client.isConfigured()).isFalse();
        assertThat(client.fetchStatuses(List.of("playable001"))).isEmpty();
        assertThat(client.searchEmbeddableVideoIds("Whiplash", "aespa", 10)).isEmpty();
        server.verify();
    }

    @Test
    @DisplayName("쿼터 초과나 서버 오류면 빈 결과를 돌려준다.")
    void emptyWhenApiFails() {
        server.expect(requestTo(containsString("youtube/v3/videos")))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));
        server.expect(requestTo(containsString("youtube/v3/search")))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThat(client(API_KEY).fetchStatuses(List.of("playable001"))).isEmpty();
        assertThat(client(API_KEY).searchEmbeddableVideoIds("Whiplash", "aespa", 10)).isEmpty();
    }

    @Test
    @DisplayName("조회할 ID 목록이 비어 있으면 요청하지 않고 빈 맵을 돌려준다.")
    void skipsEmptyVideoIds() {
        assertThat(client(API_KEY).fetchStatuses(List.of())).contains(Map.of());
        server.verify();
    }

    private YoutubeDataClient client(String apiKey) {
        return new YoutubeDataClient(builder.build(), apiKey);
    }
}
