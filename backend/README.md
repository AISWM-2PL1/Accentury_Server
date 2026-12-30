# backend

Spring Boot 4.1 (Java 25) + PostgreSQL 16. 앱과 웹이 부르는 레벨테스트 API(세션, 업로드, 결과, 후기)와
AI 서버 호출, 앱 전용 계정 API(소셜 로그인, 추가 정보, 탈퇴)와 학습 API(단어, 억양, 진도와 홈, 별과 구간 열림, 학습 점수와 전국 순위), 번역 API,
관리자 API(`/admin/v0`)를 맡는다. Refresh 토큰과 하루 한도 카운터도 PostgreSQL 표다. API 정본은 Notion
"App-Backend API 명세서"이고, 인프라와 배포는 [`infra/README.md`](../infra/README.md)가 정본이다.

## 로컬 실행

```
docker compose up -d      # PostgreSQL 16 (accentury / postgres / local, 127.0.0.1:5432)
./gradlew bootRun         # 기동 시 Flyway가 스키마와 발행본을 만든다
./gradlew test            # Testcontainers PostgreSQL - Docker가 떠 있어야 한다
```

AI 서버 없이도 기동한다 (`accentury.analysis.ai-base-url` 미설정 = 전달하지 않는 개발 모드). 설정 값과 그 이유는 전부
`src/main/resources/application.yml` 주석에 있다.

### 로그인 필수 API를 로컬에서 돌리기

계정 API, 학습 API, 번역 API는 앱 계정의 Access JWT가 있어야 한다. IdP 콘솔 없이 돌리려면 아래 설정을 준다.

| 설정 (`application.yml` 키) | 환경 변수 | 로컬에서 주는 값 |
| --- | --- | --- |
| `accentury.auth.fake-idp` | `ACCENTURY_AUTH_FAKEIDP` | `true`. `idToken`(카카오와 네이버는 `accessToken`)을 `fake:<sub>`로 보내면 IdP를 부르지 않고 그 sub로 로그인한다. deploy 프로파일에서 켜면 기동이 실패한다 (`AuthConfig`). |
| `accentury.auth.jwt-secret` | `ACCENTURY_AUTH_JWTSECRET` | 32바이트 이상의 아무 문자열. 비우면 기동마다 새 난수 키라 재기동하면 발급한 토큰이 전부 무효가 된다. |
| `accentury.translation.api-key` | `ACCENTURY_TRANSLATION_APIKEY` | Gemini API 키. 없으면 번역이 전부 503 `TRANSLATION_UNAVAILABLE`이고 나머지 API는 그대로 돈다. 가짜 번역기는 없다. |

```
./gradlew bootRun --args="--accentury.auth.fake-idp=true --accentury.auth.jwt-secret=local-jwt-secret-0123456789abcdef0123456789abcdef"
```

가입은 `POST /v0/auth/login`에 `{"provider": "GOOGLE", "idToken": "fake:dev1", "privacyConsent": true,
"privacyPolicyVersion": "<AccenturyProperties.Auth.PRIVACY_POLICY_VERSION 값>"}`를 보낸다. 계정으로 세션을 만들려면
`PUT /v0/users/me/profile`로 추가 정보를 먼저 채운다 (그 전에는 403 `AUTH_PROFILE_INCOMPLETE`). 억양 학습 채점은
AI 서버로 보내므로 `accentury.analysis.ai-base-url`과 `accentury.analysis.ai-token`도 필요하다.

게스트 계정은 가짜 IdP 없이도 만들 수 있다. `POST /v0/auth/guest`에 `{"privacyConsent": true,
"privacyPolicyVersion": "<같은 값>"}`를 보내면 토큰 쌍이 온다. 게스트 토큰은 번역(`POST /v0/translations`)과 내 계정
조회, 로그아웃, 탈퇴만 부를 수 있고 학습 API와 계정 세션 생성은 403 `AUTH_GUEST_NOT_ALLOWED`다. 같은 IP(IPv6는 /64 대역)는 하루 10개까지
만들 수 있고(429 `AUTH_GUEST_LIMIT_EXCEEDED`), 살아 있는 Refresh가 없는 게스트 계정은 정리 잡이 6시간마다 지운다.

루트 `docker compose up -d --build`(로컬 풀스택)는 fake-idp와 jwt-secret을 이미 켜 두고 가짜 AI까지
같이 띄운다 (번역 API 키는 없다). 루트 compose의 DB는 5433이라 이 디렉터리의 개발 DB(5432)와 겹치지 않는다.

## Flyway 마이그레이션

스키마 정본은 `src/main/resources/db/migration`이다. Hibernate는 `ddl-auto: validate`로만 돌아 엔티티와
스키마가 어긋나면 기동을 막고, validate가 안 보는 길이, nullable, 인덱스 집합은 `SchemaBaselineTest`가
대조한다.

`V1__baseline.sql`은 옛 V1~V12를 하나로 합친 재베이스라인 파일이다. 합친 출처 표는 그 파일 머리
주석에 있고, prod 이력에서 V1은 `1 / BASELINE` 한 행이다 (V1을 실행하지 않고 기록만 했다). 전환
경위는 `docs/wiki/infra-history.md`의 Flyway 재베이스라인 항목, 절차와 복구 경로는
[`docs/ops/rds-flyway.md`](../docs/ops/rds-flyway.md)에 있다.

| 파일 | 내용 |
| --- | --- |
| `V1__baseline.sql` | 재베이스라인 스키마와 정의 gn-2026.09.4, 그 활성 포인터 |
| `V2__app_user.sql` | 앱 계정 `app_user`와 세션의 계정 귀속 |
| `V3__test_session_user_set_null.sql` | 탈퇴 때 세션의 계정 FK를 `on delete set null`로 |
| `V4__active_version_audit_caller_ip.sql` | 활성 버전 전환 감사에 호출 IP |
| `V5__gn_2026_10_1_seven_items.sql` | 정의 gn-2026.10.1 발행, 7문항 세트 VVWVWWW |
| `V6__voice_consent.sql` | 음성 저장 선택 동의와 계정과 음성의 대응표 |
| `V7__word_learning.sql` | 단어 학습 발행본, 시도, 답안, 오답 테이블 |
| `V8__wd_gn_2026_10_1_word_learning.sql` | 단어 학습 발행본 wd-gn-2026.10.1 |
| `V9__intonation_learning.sql` | 억양 학습 발행본 테이블 |
| `V10__in_gn_2026_10_1_intonation_learning.sql` | 억양 학습 발행본 in-gn-2026.10.1 |
| `V11__gn_2026_10_2_curated.sql` | 정의 gn-2026.10.2 발행, 사람 검수본 |
| `V12__translation_subject.sql` | 번역 기록의 계정별 대체 ID 대응표 |
| `V13__intonation_learning_attempt.sql` | 억양 학습 채점 시도 |
| `V14__level_test_record.sql` | 계정의 레벨테스트 최근 등급 기록 |
| `V15__gn_2026_10_2_voice_emotion.sql` | gn-2026.10.2 음성 문항에 감정 톤을 제자리 UPDATE (아래 불변 예외) |
| `V16__learning_attendance.sql` | 계정의 출석일 기록 |
| `V17__test_session_complete_requested_at.sql` | 세션의 첫 `/complete` 호출 시각 |
| `V18__app_user_guest_provider.sql` | 계정 provider 허용 값에 GUEST 추가, 살아 있는 게스트 계정의 부분 색인 |
| `V19__translation_report.sql` | 번역 결과 신고 |
| `V20__in_gn_2026_11_1_app_curriculum.sql` | 억양 학습 발행본 in-gn-2026.11.1, 앱 학습 구간 5개 x 코스 5개 x 카드 3장 |
| `V21__wd_gn_2026_11_1_app_curriculum.sql` | 단어 학습 발행본 wd-gn-2026.11.1, 앱 학습 구간 5개 x 세트 4개 x 문항 3개 |
| `V22__word_attempt_answer_timeout.sql` | 단어 답안의 보기 null 허용, 시간 초과 답안 |
| `V23__refresh_token_and_quota.sql` | Refresh 토큰, 게스트 발급 하루 상한, 번역 일일 한도 카운터 표 |
| `V24__learning_points.sql` | 학습 점수의 세트 하루 적립, 구간 완주 보너스, 계정 총점 |
| `V25__leaderboard_alias.sql` | 순위표에 보이는 계정의 자동 별명, 순위 조회용 색인 |

| 상황 | 하는 일 |
| --- | --- |
| 빈 DB (테스트, 새 로컬) | V1부터 차례로 실행된다. |
| 옛 V1~V12 이력이 남은 로컬 DB | 체크섬이 어긋나 기동이 막힌다. `docker compose down -v && docker compose up -d`로 리셋한다 (개발 데이터는 버려도 된다). |

규칙:

- 적용된 마이그레이션 파일은 고치지 않는다 (checksum 검증). 스키마 변경도 정의 변경도 새 파일이다.
- 직전 이미지로 롤백해도 기동하게 쓴다. 컬럼 추가는 NULL 허용이나 기본값으로, 삭제와 이름 변경은 다음 릴리스로 나눈다
  (`docs/ops/deploy.md` "롤백에 안전한 마이그레이션"). PR의 `backend-test`는 Release 브랜치의 마이그레이션으로 만든 스키마에
  표마다 합성 행을 넣고 새 마이그레이션을 올려 빈 DB의 스키마와 대조한다(`FlywayUpgradeFromReleaseTest`). 로컬에서는
  `ACCENTURY_PREVIOUS_MIGRATIONS`에 Release의 `db/migration`을 꺼낸 디렉터리를 주고 돌린다(테스트 클래스 주석).
- 테스트 정의는 발행 후 불변이다 (§5.4). 대본 한 글자를 고쳐도 새 testVersion을 새 마이그레이션으로
  발행하고, 활성 전환은 배포 뒤 `PUT /admin/v0/active-version`이 따로 한다 (2단계 롤아웃).
  예외는 하나다. V15는 세션, 채점, 세트 구성이 바뀌지 않는 화면용 필드(`emotion`) 하나만 더하는 일이라
  gn-2026.10.2를 새 버전 없이 제자리에서 UPDATE한다. 활성 전환 없이 배포만으로 반영된다.
- 발행 마이그레이션은 손으로 쓰지 않는다. 레벨테스트 정의는 `tools/content/build_definition.py`, 학습 발행본
  두 개(억양, 단어)는 `tools/content/build_app_curriculum.py`가 만든다. 학습 발행본도 발행 후 불변이고 활성
  포인터가 없다. 서버가 발행 시각이 가장 늦은 행을 쓴다. 그래서 새 학습 발행본은 배포만으로 바뀌고, 앞선
  발행본의 진도와 별은 목록과 구간 요약에서 빠진다 (기록은 남는다). 별과 세트 점수는 저장하지 않고 조회 때
  시도 기록에서 계산하며, 별 구간과 필요 별 같은 정책 값은 `LearningStars` 한 곳에 있다.
- 학습 점수는 별과 달리 저장한다. 전국 순위에 쓰는 누적 점수라 발행본이 바뀌어도 받은 점수가 남는다. 세트를 마치면
  구간 번호 x 10 x 별 수를 하루에 한 번, 구간의 세트를 모두 완료하면 구간 번호 x 100을 한 번 받는다. 적립은 더하지 않고
  시도 기록에서 다시 계산해 저장된 값보다 클 때만 쓴다. 세트 완료와 억양 채점 완료의 커밋 뒤, 그리고 구간 요약 조회 때
  그 계정의 적립을 맞추고, 기동 3분 뒤와 그 뒤 하루 한 번 완료 기록이 있는 모든 계정을 대조해 지난 기록의 소급과 빠진
  적립을 채운다. 숫자와 규칙은 `LearningPointPolicy` 한 곳에 있고, 숫자를 올리면 다음 대조가 지난 날짜의 적립도 올린다.
- 전국 순위는 학습 점수 총점으로 계정을 한 줄로 세운다. 캐시 없이 조회할 때마다 계산하고, 동점은 그 총점에 먼저 닿은
  계정이 위다. 순위표의 이름은 서버가 지은 별명뿐이다. 낱말은 `LeaderboardAliasWords` 한 곳에 있고, 낱말을 더할 때는
  어느 꾸밈말과 어느 이름을 붙여도 놀림으로 읽히지 않는지 모든 조합을 다시 본다. 별명은 점수가 처음 적립될 때 같은
  트랜잭션에서 생기고 계정당 하루 5번까지 다시 뽑을 수 있다. 응답과 로그에 계정 id, 이메일, 이름, 로그인 닉네임을 싣지 않는다.
- 학습 발행본의 `level`은 앱 학습 탭의 구간 번호(1부터 5)다. 구간 1이 가장 쉽고 구간 안에서는 `seq`가 클수록
  어렵다. 순서의 근거는 레벨테스트 실사용 기록의 문항별 집계(`tools/content/item_difficulty.py`가 만든
  `difficulty_gn_2026_11.json`)이고, 문항별 배치는 `tools/content/curriculum_gn_2026_11.md`에 있다. 첫 발행본
  (V8, V10)을 만든 `build_word_learning.py`와 `build_intonation_learning.py`는 그 발행본을 다시 만들 때만 쓴다.
- 정의를 품은 파일의 주석에 달러 인용 구분자 문자열을 적지 않는다. 앱, iOS, 웹의 발행본 전수 검사가 복사본
  (Accentury_App `fixtures/definitions/<버전>/`)에서 처음 만나는 구분자 두 개 사이를 정의 JSON으로 읽는다.
- 테스트 전용 발행본은 `src/test/resources/db/testdata`(V899 더미 gn-2026.08.1과 테스트 활성 되돌림, V900
  구버전, V901 풀 픽스처)에 두고 test 프로파일만 읽는다 (`application-test.yml`).
