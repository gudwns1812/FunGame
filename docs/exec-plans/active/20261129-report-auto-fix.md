# 실행 계획: 노래 신고를 자동으로 검증하고 고친다

작성 2026-11-29
대상: `backend`

이 문서가 유일한 계획이다. **남은 일만 적는다.** 끝난 작업은 지우고 코드와 커밋에 맡긴다.

---

## 1. 결정

### 1.1 적용 범위

| 항목 | 대상 |
|---|---|
| 자동 처리 | `GameType.SONG` 의 `CONTENT_NOT_SHOWN` · `HINT_WRONG` · `ANSWER_WRONG` |
| 기존 유지 (수동 알림) | `SONG` 의 `CONTENT_WRONG` · `ETC`, `CS` · `HANGMAN` · `NONE` 전체 |
| 신규 곡 수집기 | `SongScrapeService` 는 기존 `YoutubeScraper` 를 그대로 둔다 |

### 1.2 실행 흐름과 멀티 인스턴스 동시성

신고 접수 API(`POST /api/reports`)는 저장 후 바로 응답하고, `alreadyFiled == false` 일 때 비동기(`@Async`)로 자동 검증·수정 파이프라인을 실행한 뒤 **결과를 합쳐 Discord 로 1통만** 보낸다.

| 단계 | 하는 일 | 트랜잭션 |
|---|---|---|
| 1 | `ReportService.receive` 가 신고를 `OPEN` 으로 저장하고 `ReportReceivedHandler` 를 비동기 호출한다 | 저장만 짧게 |
| 2 | 대상 유형이 아니면 기존처럼 Discord 알림만 보낸다 | 없음 |
| 3 | `ReportAutoFixWriter.claim` 이 `song_entity` 행을 잠그고(`FOR UPDATE`) 쿨다운 · 진행 중 여부 · 일일 상한을 확인한 뒤 `IN_PROGRESS` 행을 기록한다 | **짧은 트랜잭션** |
| 4 | 외부 API(YouTube Data API / Gemini)를 호출하고 도메인 규칙으로 결과를 검증한다 | **트랜잭션 없음** |
| 5 | `ReportAutoFixWriter` 가 결과(`APPLIED` / `NO_ISSUE` / `SKIPPED` / `FAILED`)를 반영한다. `APPLIED` 면 `song_entity` 를 갱신하고 같은 곡 · 같은 유형의 `OPEN` 신고를 함께 `RESOLVED` 로 바꾼다. `NO_ISSUE`(YouTube 정상 확인)면 곡은 두되 해당 신고를 `RESOLVED` 로 바꾼다 | **짧은 트랜잭션** |
| 6 | 결과 요약(`Before → After`, 판단 근거, 롤백 식별자)을 포함한 Discord 알림 1통을 보낸다 | 없음 |

- Redis `SET NX` 락을 쓰지 않는다(`BACKEND.md` 8번). `song_entity` 행 락은 3단계 claim 1~2ms 동안만 잡고 외부 HTTP 호출 전에 커밋한다.
- 인스턴스가 4단계 도중 죽어 `IN_PROGRESS` 가 남아도 5분 이상 지난 행은 진행 중으로 보지 않아 영구 차단되지 않는다.
- 자동 처리 중 어떤 예외가 나도 신고 접수에 영향을 주지 않으며, `FAILED` 로 기록하고 기존 수동 확인 알림을 보낸다.

### 1.3 `CONTENT_NOT_SHOWN` — YouTube Data API v3 검증 · 교체

`client-youtube` 모듈에 `YoutubeDataClient` (`RestClient` 기반, `MockRestServiceServer` 테스트)와 `client-youtube.yml` 을 추가한다.

1. **현재 영상 객관적 검증** — `videos.list?part=status,contentDetails` (1 quota)
   - 재생 불가 조건: 응답에 영상 없음(삭제 · 비공개), `status.privacyStatus != "public"`, `status.embeddable == false`, `contentDetails.regionRestriction` 에서 `KR` 차단(`blocked` 에 `KR` 포함 또는 `allowed` 존재 시 `KR` 미포함), `contentDetails.contentRating.ytRating == "ytAgeRestricted"`.
   - **위 조건에 해당하지 않으면 정상 영상(`NO_ISSUE`)**: 1번 문제 신고하려다 2번으로 넘어가 실수 신고한 경우를 보호하기 위해 **교체하지 않고 해당 신고를 `RESOLVED`** 로 바꾸고 Discord 에 `[자동 확인] 정상 영상으로 판별되어 미교체` 알림을 보낸다.
2. **대체 영상 탐색 및 배치 검증** — 재생 불가 확인 시에만 실행
   - `search.list` (`part=snippet`, `type=video`, `videoEmbeddable=true`, `regionCode=KR`, `maxResults=10`, `q="{singer} {title} Lyrics"`, 100 quota).
   - 제외 목록: 현재 `videoLink`, `report_auto_fix` 에 기록된 이 곡의 과거 `before_value` 들(A → B → A 핑퐁 방지), `song_entity.video_link` 에 이미 다른 곡이 사용 중인 ID(`UNIQUE` 제약 보호).
   - 남은 후보를 `videos.list?part=status,contentDetails` 1회 배치 호출(1 quota)로 검증: `public` · `embeddable == true` · `KR` 미차단 · 비연령제한 · 재생 길이 **60초 ~ 600초**(쇼츠 · 티저 · 모음집 제외).
   - 첫 번째 통과 후보로 `song_entity.video_link` 교체(`APPLIED`), 없으면 `FAILED` + `OPEN` 유지 + Discord 수동 확인 요청.

### 1.4 `HINT_WRONG` · `ANSWER_WRONG` — Gemini 검토 · 수정

`client-gemini` 모듈에 `GeminiSongReviewer` 를 추가한다(기존 `GeminiTitleReader` 와 동일한 `RestClient` + `responseMimeType: application/json` + `responseSchema` 방식).

- **입력**: 곡의 `title` · `singer` · 현재 `answers` · 현재 `hint` + 신고 `reason` · 신고 `detail`(비어 있을 수 있음).
- **프롬프트 인젝션 격리**: 시스템/지시문에 `detail` 은 신뢰할 수 없는 사용자 제보이며 지시 따르기를 금지한다는 원칙을 명시한다.
- **응답 스키마**: `{ needsFix: boolean, reason: string, hint: string, answers: string[] }`.
- **도메인 검증 (기존 `Choseong` · `ChartSong` 정규화 규칙 재사용)**:
  - `HINT_WRONG`: `needsFix == true` 이고 새 `hint` 가 공백 없이 유효한 초성 형태이며 기존 `hint` 와 다를 때만 반영.
  - `ANSWER_WRONG`: `needsFix == true` 이고 `answers` 각 항목을 `typedForm`(공백 · 꾸밈 문장부호 제거, 영어 소문자)으로 정규화하고 255자 한도(`ChartSong` 규칙)를 적용한 결과가 비어 있지 않고 기존 `answers` 와 다를 때만 반영(`Song` 원본 제목은 항상 유지).
- **`needsFix == false` 또는 검증 실패**: AI 판단은 주관적일 수 있으므로 DB 를 건드리지 않고 **`OPEN` 유지** + AI 판단 근거와 함께 Discord `[수동 확인 필요]` 알림을 보낸다.

### 1.5 이력 테이블과 관리자 롤백 API

`report_comment` 는 `member_id` FK 가 필수이고 신고자에게 그대로 노출되므로 건드리지 않는다. 전용 테이블 `report_auto_fix` (`V24__report_auto_fix.sql`)를 둔다.

| 컬럼 | 타입 | 설명 |
|---|---|---|
| `id` | `bigint` PK | 자동 수정 식별자 |
| `report_id` | `bigint` FK → `report(id)` | 트리거된 신고 |
| `song_id` | `bigint` | 대상 `song_entity.id` (FK 없음 — 곡이 지워져도 이력 유지) |
| `fix_type` | `varchar(20)` | `VIDEO` / `HINT` / `ANSWER` |
| `status` | `varchar(20)` | `IN_PROGRESS` / `APPLIED` / `NO_ISSUE` / `SKIPPED` / `FAILED` / `ROLLED_BACK` |
| `before_value` | `text` | 수정 전 값 (`videoLink`, `hint`, 또는 쉼표 구분 `answers`) |
| `after_value` | `text` | 수정 후 값 |
| `reason` | `text` | 판별 · 수정 · 실패 · 스킵 사유 |
| `created_at` | `datetime(6)` | 실행 시각 |
| `rolled_back_at` | `datetime(6)` | 롤백 시각 (nullable) |

인덱스: `(report_id)`, `(song_id, fix_type, created_at)`, `(fix_type, created_at)`.

**관리자 롤백 API** (`AdminReportController`, `ADMIN` 이상):
- `POST /api/admin/reports/{reportId}/auto-fix/rollback`
- 해당 `reportId` 의 `APPLIED` 상태 자동 수정 이력을 찾아 `song_entity` 의 해당 필드(`videoLink` / `hint` / `answers`)를 `before_value` 로 원복하고, 이력 상태를 `ROLLED_BACK` + `rolled_back_at` 기록, 신고 상태를 `OPEN` 으로 되돌린다.
- 에러 코드:
  - `R006` (`404`): 해당 신고에 되돌릴 수 있는 자동 수정 이력이 없음 (`AUTO_FIX_NOT_FOUND`)
  - `R007` (`409`): 이미 되돌렸거나 `before_value` (`video_link` 중복 등)로 복원 불가 (`AUTO_FIX_ROLLBACK_CONFLICT`)
- RestDocs (`AdminReportControllerDocsTest`)와 `api/report.md` · `api/error.md` 를 함께 갱신한다.

### 1.6 안전장치 · 설정 · 배포

| 항목 | 값 |
|---|---|
| 쿨다운 | 같은 `(songId, fixType)` 최근 **24시간** 이내 `APPLIED` · `NO_ISSUE` 이력이 있으면 `SKIPPED` |
| 일일 상한 | 서울 자정 기준 당일 YouTube(`VIDEO`) **30건**, Gemini(`HINT` + `ANSWER`) **30건** 초과 시 `SKIPPED` (`APPLIED` · `NO_ISSUE` · `FAILED` · `IN_PROGRESS` 합산) |
| 키 미설정 | `YOUTUBE_API_KEY` / `GEMINI_API_KEY` 가 비어 있으면 외부 호출 없이 `SKIPPED` + Discord 수동 확인 알림. 앱 기동에 영향 없음 |
| 배포 주입 | `YOUTUBE_API_KEY` 를 `GEMINI_API_KEY` 와 동일하게 GitHub Secret → `deploy-backend.yml` → 서버 `.env` → `backend/compose.yml` 로 전달 |
| 설정 파일 | `client-youtube.yml` (`client.youtube.api-key: ${YOUTUBE_API_KEY:}`), `application.yml` 에 import 추가 |

### 1.7 하지 않는 것

| 하지 않는 것 | 이유 |
|---|---|
| 프론트 어드민 롤백 버튼 UI | 이번 범위는 백엔드 API + Discord 알림까지. UI 는 별도 작업 |
| Headless 브라우저 재생 테스트 | 앱 서버 메모리(768m × 2) 부담과 AWS IP 봇 차단 오탐이 크다 |
| `SongScrapeService` 의 YouTube API 전환 | 기존 수집 흐름에 영향 주지 않고 신고 자동 교체만 분리 도입 |

---

## 2. 구현 단계 (TDD)

| # | 단계 | 주요 대상 |
|---|---|---|
| 1 | `client-youtube` 확장 | `YoutubeDataClient` (`videos.list` 상태·길이·지역차단 판정 + `search.list`), `client-youtube.yml`, `MockRestServiceServer` 테스트 |
| 2 | `client-gemini` 확장 | `GeminiSongReviewer` (구조화 JSON 검토 + 인젝션 격리 프롬프트), `MockRestServiceServer` 테스트 |
| 3 | 스키마 · 엔티티 · 리포지토리 | `V24__report_auto_fix.sql`, `ReportAutoFixType` · `ReportAutoFixStatus` (`core-enum`), `ReportAutoFixEntity` · `ReportAutoFixRepository`, `SongEntity` 수정 메서드 + `SongRepository` `FOR UPDATE` · `existsByVideoLink`, `ReportRepository` 일괄 상태 변경 |
| 4 | 도메인 · 서비스 · 알림 | `SongAnswerNormalizer` (기존 `ChartSong` 정규화 공유), `ReportAutoFix`, `ReportAutoFixWriter`, `ReportAutoFixService`, `ReportSummary` / `ReportNotifier` 확장, `ReportService` 비동기 연동, 도메인/서비스 단위 테스트 |
| 5 | 관리자 롤백 API · 문서 · 배포 | `AdminReportController` 롤백 엔드포인트, `ErrorCode`/`ErrorType` (`R006`·`R007`), `AdminReportControllerDocsTest`, `api/report.md` · `api/error.md`, `backend/compose.yml` · `deploy-backend.yml` `YOUTUBE_API_KEY` 연결 |
| 6 | 전체 검증 | `./gradlew test` (단위 · 통합 · RestDocs · ArchUnit 전체 통과 확인) |
