package com.fungame.songquiz.client.youtube;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Slf4j
@Component
public class YoutubeDataClient {

    private static final String VIDEOS_ENDPOINT = "https://www.googleapis.com/youtube/v3/videos";
    private static final String SEARCH_ENDPOINT = "https://www.googleapis.com/youtube/v3/search";
    private static final String REGION_KR = "KR";
    private static final String PRIVACY_PUBLIC = "public";
    private static final String AGE_RESTRICTED = "ytAgeRestricted";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(15);

    @JsonIgnoreProperties(ignoreUnknown = true)
    record VideosResponse(List<VideoItem> items) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record VideoItem(String id, Status status, ContentDetails contentDetails) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Status(String privacyStatus, Boolean embeddable) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ContentDetails(String duration, RegionRestriction regionRestriction, ContentRating contentRating) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record RegionRestriction(List<String> allowed, List<String> blocked) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ContentRating(String ytRating) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record SearchResponse(List<SearchItem> items) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record SearchItem(SearchId id) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record SearchId(String videoId) {
    }

    private final RestClient restClient;
    private final String apiKey;

    @Autowired
    public YoutubeDataClient(RestClient.Builder restClientBuilder,
                             @Value("${client.youtube.api-key:}") String apiKey) {
        this(restClientBuilder.requestFactory(timeoutRequestFactory()).build(), apiKey);
    }

    YoutubeDataClient(RestClient restClient, String apiKey) {
        this.restClient = restClient;
        this.apiKey = apiKey;
    }

    public boolean isConfigured() {
        return apiKey != null && !apiKey.isBlank();
    }

    public Optional<Map<String, YoutubeVideoStatus>> fetchStatuses(List<String> videoIds) {
        if (videoIds.isEmpty()) {
            return Optional.of(Map.of());
        }
        if (!isConfigured()) {
            log.warn("YouTube API 키가 없어 영상 상태 {}건을 조회하지 않았다", videoIds.size());
            return Optional.empty();
        }

        URI uri = UriComponentsBuilder.fromUriString(VIDEOS_ENDPOINT)
                .queryParam("part", "status,contentDetails")
                .queryParam("id", String.join(",", videoIds))
                .queryParam("key", apiKey)
                .build()
                .encode()
                .toUri();

        try {
            VideosResponse response = restClient.get()
                    .uri(uri)
                    .retrieve()
                    .body(VideosResponse.class);

            Map<String, YoutubeVideoStatus> result = new LinkedHashMap<>();
            if (response != null && response.items() != null) {
                for (VideoItem item : response.items()) {
                    if (item.id() != null && !item.id().isBlank()) {
                        result.put(item.id(), toStatus(item));
                    }
                }
            }
            return Optional.of(Map.copyOf(result));
        } catch (RestClientException e) {
            log.warn("YouTube 영상 상태 조회에 실패했다. videoIds={}", videoIds, e);
            return Optional.empty();
        }
    }

    public Optional<List<String>> searchEmbeddableVideoIds(String title, String singer, int maxResults) {
        if (!isConfigured()) {
            log.warn("YouTube API 키가 없어 대체 영상을 검색하지 않았다: {} - {}", singer, title);
            return Optional.empty();
        }

        String query = singer + " " + title + " Lyrics";
        URI uri = UriComponentsBuilder.fromUriString(SEARCH_ENDPOINT)
                .queryParam("part", "snippet")
                .queryParam("type", "video")
                .queryParam("videoEmbeddable", "true")
                .queryParam("regionCode", REGION_KR)
                .queryParam("maxResults", maxResults)
                .queryParam("q", query)
                .queryParam("key", apiKey)
                .build()
                .encode()
                .toUri();

        try {
            SearchResponse response = restClient.get()
                    .uri(uri)
                    .retrieve()
                    .body(SearchResponse.class);

            Set<String> ids = new LinkedHashSet<>();
            if (response != null && response.items() != null) {
                for (SearchItem item : response.items()) {
                    if (item.id() != null && item.id().videoId() != null && !item.id().videoId().isBlank()) {
                        ids.add(item.id().videoId());
                    }
                }
            }
            return Optional.of(List.copyOf(ids));
        } catch (RestClientException e) {
            log.warn("YouTube 대체 영상 검색에 실패했다: {} - {}", singer, title, e);
            return Optional.empty();
        }
    }

    private static YoutubeVideoStatus toStatus(VideoItem item) {
        boolean publicVideo = item.status() != null && PRIVACY_PUBLIC.equalsIgnoreCase(item.status().privacyStatus());
        boolean embeddable = item.status() != null && Boolean.TRUE.equals(item.status().embeddable());
        boolean blockedInKr = isBlockedInKr(item.contentDetails());
        boolean ageRestricted = isAgeRestricted(item.contentDetails());
        long durationSeconds = parseDurationSeconds(item.contentDetails());

        return new YoutubeVideoStatus(
                item.id(), publicVideo, embeddable, blockedInKr, ageRestricted, durationSeconds);
    }

    private static boolean isBlockedInKr(ContentDetails details) {
        if (details == null || details.regionRestriction() == null) {
            return false;
        }

        RegionRestriction restriction = details.regionRestriction();
        if (restriction.blocked() != null && restriction.blocked().contains(REGION_KR)) {
            return true;
        }
        return restriction.allowed() != null && !restriction.allowed().isEmpty()
                && !restriction.allowed().contains(REGION_KR);
    }

    private static boolean isAgeRestricted(ContentDetails details) {
        if (details == null || details.contentRating() == null) {
            return false;
        }

        return AGE_RESTRICTED.equalsIgnoreCase(details.contentRating().ytRating());
    }

    private static long parseDurationSeconds(ContentDetails details) {
        if (details == null || details.duration() == null || details.duration().isBlank()) {
            return -1;
        }

        try {
            return Duration.parse(details.duration()).getSeconds();
        } catch (DateTimeParseException e) {
            return -1;
        }
    }

    private static SimpleClientHttpRequestFactory timeoutRequestFactory() {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(CONNECT_TIMEOUT);
        requestFactory.setReadTimeout(READ_TIMEOUT);

        return requestFactory;
    }
}
