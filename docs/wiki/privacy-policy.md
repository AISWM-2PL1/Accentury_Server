# 개인정보처리방침 근거 장부 (KAN-176)

`infra/privacy/privacy.html`에 적힌 문장 하나하나가 **어떤 코드·티켓·결정을 근거로 삼았는지**를
드는 장부다. 방침 본문이 정본이고 이 문서는 그 뒤를 받친다 — 왜 그렇게 썼는가, 그리고 코드가
바뀌면 본문의 어디를 고쳐야 하는가.

이 장부가 따로 필요한 이유는 문서가 코드보다 오래 살기 때문이다. "분석이 끝나면 즉시 삭제한다",
"14일 보관한다" 같은 문장은 우리가 코드로 지키고 있는 약속인데, 그 코드를 고치는 사람에게는
방침이 보이지 않는다. 계약 테스트(`infra/privacy/privacy.test.mjs`)가 핵심 수치를 붙들어 1차
경보를 울리고, 테스트가 못 붙드는 나머지 문장은 이 표가 맡는다.

- 티켓: **KAN-176** (방침 본문 작성)
- 본문 정본: [`infra/privacy/privacy.html`](../../infra/privacy/privacy.html) — 14개 절
- 계약 테스트: [`infra/privacy/privacy.test.mjs`](../../infra/privacy/privacy.test.mjs) 44건 (KAN-387에서 학습 점수와 순위 절 검사 2건을 더하고 1항 표 행 목록에 1행, 계정 절 검사에 문구 1건을 더했다. KAN-379에서 환경별 블록 표식 검사 2건(표식 짝, 두 환경 본문 일치)을 빼고 표식이 없는지 보는 검사 1건을 더했다. KAN-343에서 탈퇴 경로와 번역 신고 1건을 더하고 1항 표 행 목록에 번역 신고 1행을 더했다. KAN-329에서 게스트 계정 절 1건을 더하고 1항 표 행 목록에 게스트 2행을 더했다. KAN-328에서 계정 절 검사에 성별 선택 항목 문구 4건을, 리뷰 반영으로 계정 절에 제공자 성별 미사용 2건과 3항 검사에 성별 미저장 2건을 더했다(기존 테스트에 검사를 더해 건수는 그대로). KAN-286에서 1항 표 행 목록에 출석 기록 1행과 계정 절 예외 문구 1건을 더했다(기존 테스트에 검사를 더해 건수는 그대로). KAN-268에서 1항 표 행 목록에 단어 학습과 최근 등급 2행, 계정 절 검사에 예외 문구 1건을 더하고 억양 학습 예외 문구를 고쳐 썼다. KAN-267에서 억양 학습 1건 추가. KAN-266에서 사투리 번역기 1건 추가. KAN-276에서 단어 답안 기록 1건 추가와 분석 정보 대상 확대. KAN-274에서 출신 지역, 로그인 없는 앱 판, 분석 정보 보관, 로그인 전용 문장 잔존 검사 4건 추가. KAN-269에서 선택 동의 3건을 더하고 환경별 본문 3건을 고쳐 썼다. 그 가운데 staging 전용 고지 검사는 두 환경 본문 일치 검사로 바꿨다. KAN-240에서 계정 절 4건과 방침 버전 3건 추가. KAN-239에서 환경별 본문 3건 추가. 1항 표 검사는 행 목록으로 확장한다 - KAN-164 행 포함. KAN-196 1단계에서 사업자 확정 3건, KAN-197 1단계에서 웹 사업자 1건, KAN-211 4단계에서 이용 후기 2건 추가), CI `edge-test` 잡에 결선 (`.github/workflows/test.yml`)
- 이용 후기: **KAN-211** (2026-09-15). 앱 계정(KAN-223)이 생기기 전까지는 회신 이메일이 이 서비스가 받는 유일한 개인 식별 정보였다. 구현 정본은 [`feedback.md`](feedback.md)
- 계정 PII: **KAN-240** (2026-09-29). 앱 소셜 로그인(KAN-223)의 `app_user`가 이메일, 이름, 생년월일, 성별, 출신 지역, IdP 식별값을 담는 첫 PII 테이블이라 1, 3, 5, 6, 7, 11, 12, 14항을 계정 기준으로 고쳤다. 방침 버전은 `2026-09-29`이고 서버가 가입 동의를 이 값과 정확 일치로만 받는다 (4절 「방침 버전」)
- 음성 저장 선택 동의: **KAN-269** (2026-10-04). 음성 저장과 AI 모델 학습 활용에 선택 동의한 응시의 음성을 두 환경 모두 음성 전용 버킷에 보관한다. 「음성은 저장하지 않는다」를 선택 동의를 하지 않은 경우로 한정하고 1, 3, 5, 6, 7, 11, 12항을 고쳤다. staging 전용 고지 블록은 비웠다. 방침 버전은 `2026-10-04`다
- 학습 점수와 전국 순위: **KAN-386, KAN-387** (2026-12-30). 로그인한 앱에서 학습 세트를 끝낸 날의 점수 적립(V24 `learning_point_grant`), 구간 완주 보너스(`learning_point_level_bonus`), 총점(`learning_point_total`)과 서버가 지은 순위표 별명(V25 `leaderboard_alias`)을 계정에 탈퇴까지 남긴다. 순위 화면에서 별명과 점수와 순위가 로그인한 다른 이용자에게 보인다. 이름, 이메일, 로그인 닉네임과 프로필 이미지, 출신 지역, 계정 식별자는 응답에 싣지 않는다. 1항 표 1행, 새 절 「학습 점수와 순위 (앱)」, 계정 절, 2항 맺음 문단, 5항, 12항을 고쳤다. 방침 버전은 `2026-10-20` 그대로다 (2026-12-30 사용자 결정 - 문안만 수정)
- 음성 저장 동의 문구 수신처: **KAN-366** (2026-11-24). App Store 5.1.1(i)/5.1.2(i) 거절(빌드 17, 2026-11-20) 대응으로 앱과 웹의 음성 저장 동의 문구에 「녹음은 Accentury가 직접 운영하는 서버(AWS 서울)로 보내 분석하고 외부 AI 회사에는 보내지 않는다」를 넣고 음성 저장 동의 버전(`AccenturyProperties.Training.VOICE_CONSENT_VERSION`)을 `2026-10-04`에서 `2026-11-24`로 올렸다. 서버는 새 버전만 받는다. 경로별로 보면, 익명 세션 생성(웹, 로그인 없는 앱)에 옛 버전이 오면 400 `VALIDATION_FAILED`이고 클라이언트가 동의 없이 한 번 다시 만든다. 계정 동의 PUT은 앱이 서버 `currentVersion`을 실어 보내므로 옛 빌드에서도 새 버전으로 기록된다. 옛 버전으로 이미 동의한 계정과 세션은 재동의 없이 유효하다(5절 결정 기록). 방침 본문은 고치지 않았고 방침 버전은 `2026-10-20` 그대로다
- 탈퇴 경로와 번역 신고: **KAN-343** (2026-11-10). 자체 App Store 가이드라인 감사에서 나왔다. 6항과 5항의 「앱 안 탈퇴는 준비 중」을 앱 안 탈퇴 경로로 고치고, 탈퇴 때 카카오와 네이버의 연결 해제를 요청한다는 것을 적었다. 번역 결과 신고 기록(V19 `translation_report`)을 1항 표 1행과 「사투리 번역기 (앱)」 절, 4항 Slack `<dl>`, 5항에 더했다. 선택 동의 음성과 연결 기록은 지금처럼 탈퇴 뒤에도 남긴다(KAN-269 결정 유지). 방침 버전은 `2026-10-20` 그대로다 (2026-11-10 결정 - 문안만 수정)
- 게스트 계정: **KAN-329** (2026-11-10). App Store 심사 지침 5.1.1(v)에 따라 로그인 없이 사투리 번역기를 쓰는 게스트 계정을 서버가 발급한다. 1항 표에 「게스트 계정 (앱)」과 「게스트 계정 발급 횟수 (앱)」 2행, 새 절 「게스트 계정 (앱)」, 번역기 절, 머리말, 5, 6, 7, 12항을 고쳤다. 방침 버전은 `2026-10-20` 그대로다 (2026-11-10 결정 - 기존 가입자에게 바뀌는 처리가 없고 게스트는 게스트 절이 들어간 게시본에 동의하고 만들어진다)
- 성별 선택 항목화: **KAN-328** (2026-11-10). App Store 심사 지침 5.1.1(v)에 따라 성별을 필수에서 선택으로 바꿨다. 프로필 완료 판정이 성별을 보지 않고, 1항 표 「계정 (앱)」 행과 「계정」 절의 성별에 선택 항목 표기를 붙였다. 로그인 제공자(카카오, 네이버)가 준 성별은 저장하지 않고 이용자가 추가 정보 화면에서 고를 때만 저장한다(PR #68 리뷰 반영, 「계정」 절과 3항 제공자 표 아래 문단). 방침 버전은 `2026-10-20` 그대로다 (2026-11-10 결정 - 수집이 줄어드는 변경이라 재동의가 필요 없다)
- 사투리 번역기 호출 수: **KAN-322** (2026-11-07). LLM이 거절하는 문장의 반복을 막으려고 번역 서버 요청 횟수를 계정당 하루 20번, 요청을 분당 6번으로 제한하면서 1항 「번역 이용 횟수 (앱)」 행과 「사투리 번역기 (앱)」 절에 보관 항목과 두 상한을 더했다. 방침 버전은 `2026-10-20` 그대로다 (2026-11-07 결정 - 문안만 수정)
- 사투리 번역기 양방향: **KAN-316** (2026-11-04). 번역기가 사투리 → 표준어도 되면서 1항 「사투리 번역기 (앱)」 절을 양방향 문구로 바꾸고 기록 항목에 「번역 방향」을 더했다. 2항과 4항의 이용 목적은 「번역 결과(사투리 또는 표준어) 생성」이다. 방침 버전은 `2026-10-20` 그대로다 (2026-11-04 결정) - 새 항목 「번역 방향」은 요청의 속성(사용자가 고른 버튼)이지 이용자를 식별하거나 새로 수집하는 정보가 아니고, 전송 상대와 보관 장소와 기간도 같아 재동의가 필요한 변경으로 보지 않았다. 변경 시점은 아래 결정 이력 표에 남긴다.
- 사투리 번역기: **KAN-266** (2026-10-09). 로그인한 앱의 번역기 입력이 Google LLC(Gemini API 무료 등급)로 가고 구글이 제품 개선에 쓸 수 있으며, prod는 번역 기록(입력, 출력, 결과 종류, 처리 시간)을 대체 ID로만 보관한다. 1, 2, 3, 4, 5, 6, 12항을 고쳤다. 방침 버전은 `2026-10-04` 그대로다 (2026-10-08 결정 - 문안만 수정, 동의는 방침 고지로 갈음)
- 억양 학습 채점: **KAN-267** (2026-10-10). 로그인한 앱의 억양 학습 시도 기록(점수, 올리고 내릴 음절 등)을 계정에 탈퇴까지 남기고, 음성 저장에 동의한 계정의 학습 녹음은 음성 버킷의 학습 트리에 보관한다. 1항 표와 「음성 저장과 AI 모델 학습 활용」, 새 절 「억양 학습 (앱)」, 계정 절, 5항을 고쳤다. 방침 버전은 `2026-10-04` 그대로다 (2026-10-10 결정 - 문안만 수정)
- 학습 진도와 홈 상태: **KAN-268** (2026-10-11). 단어 학습 기록(KAN-265의 시도, 답안, 오답)을 처음 고지하고, 로그인한 앱의 레벨테스트 최근 등급 1건(V14 `level_test_record`)을 계정에 탈퇴까지 남긴다. 진도와 완료 표시는 시도 기록에서 계산하고 따로 저장하지 않는다. 1항 표 2행, 새 절 「단어 학습 (앱)」과 「레벨테스트 최근 등급 (앱)」, 「억양 학습 (앱)」의 진도 문단, 테스트 세션 절, 계정 절, 5항을 고쳤다. 방침 버전은 `2026-10-04` 그대로다 (2026-10-11 결정 - 문안만 수정, 재동의 불필요)
- 연속 출석: **KAN-286** (2026-10-14). 로그인한 앱에서 레벨테스트를 끝내거나 단어 세트를 끝내거나 억양 채점이 끝난 날짜(KST)를 계정에 하루 1건(V16 `learning_attendance`) 탈퇴까지 남긴다. 무엇을 했는지와 시각은 남기지 않는다. 1항 표 1행, 새 절 「출석 기록 (앱)」, 계정 절, 5항을 고쳤다. 방침 버전을 `2026-10-15`로 올렸다 (2026-10-15 사용자 결정, 앱 상수도 함께). prod 게시일에 맞춰 `2026-10-20`으로 다시 올렸다 (2026-10-20 사용자 결정)
- 호스팅과 게시 경로: **KAN-133** — `infra/privacy/README.md`, `scripts/publish-privacy.sh`
- 앱 안 링크: **KAN-177** — 인트로 하단 한 줄, 구현 완료. 계약과 여는 방법은 [`webview-bridge.md` §4](webview-bridge.md), URL 정본은 `web/src/legal/privacyPolicy.ts` · 스토어 등록: **KAN-174**(Play) **KAN-175**(App Store)
- 광고 도입: **KAN-196**(앱 SDK·동의 UI·ATT·스토어 신고) **KAN-197**(웹 광고). 사업자는 **앱이 Google LLC의 Google AdMob**(2026-09-11 팀장 결정, Firebase 프로젝트 공유), **브라우저 단독 실행이 같은 회사의 Google AdSense**(2026-09-13 팀장 결정 — AdMob은 웹을 지원하지 않는다, [`ads-web-adsense.md`](ads-web-adsense.md)). KAN-196은 전 단계 완료, KAN-197도 전 단계 완료(2026-09-13 — 1단계 방침·동의 문안·문서, 2단계 웹 동의 저장, 3단계 태그·슬롯, 4단계 배포 변수·`ads.txt`). 코드는 닫혔고 **광고가 실제로 나오기까지 남은 것은 사람 손의 절차**다 — AdSense 가입·사이트 심사·변수 등록이고, 그 표가 [`ads-web-adsense.md`](ads-web-adsense.md) §10이다
- 카카오 공유 웹훅 수신: **KAN-164**. 1, 5, 9항에 반영했다 (KAN-176 작업 브랜치가 갈라진 뒤 Dev에 들어온 것을 PR #89 리뷰에서 따라잡았다)

## 1. 절별 근거 매핑

본문 절 번호 순이다. 「계약 테스트」 열은 `privacy.test.mjs`의 테스트 이름이고, 비어 있으면
그 문장은 테스트가 아니라 이 표만으로 지켜진다.

### 1항 — 처리 목적·항목·보유 기간

표의 행 단위로 쪼갠다.

| 표의 행 | 핵심 주장 | 근거 | 계약 테스트 |
|---|---|---|---|
| 음성 녹음 | 분석이 끝나면 즉시 삭제 | `ai/app/tempstore.py:10-14` (컨텍스트 매니저가 성공·실패·예외·취소 모두 `finally`에서 삭제), KAN-27 | `음성은 분석 직후 즉시 삭제라고 적혀 있다`·`1항 표의 보유 기간이 행마다 코드와 맞는다` |
| 음성 저장과 학습 활용 (선택 동의) | 음성 저장과 AI 모델 학습 활용은 필수 방침 동의와 별개인 선택 동의이고 거부해도 이용 제한이 없다. 대상은 웹과 앱에서 동의한 응시자이며 동의 문안이 만 14세 이상 확인을 겸한다. 게시 본문은 원본 그대로다(환경은 prod 하나) | 2026-10-04 사용자 결정 (KAN-269, 5절 결정 기록). 구현은 `backend`의 `training` 패키지(`VoiceConsents`가 업로드마다 동의를 판정하고 `S3TrainingSampleStore`가 저장 직전에 다시 확인한다), `session/SessionService`(익명 세션의 `voiceConsentVersion`), `auth/UserService`(계정 동의 등록과 철회), `V6__voice_consent.sql`(동의 열과 대응표 `training_voice_owner`)이다. 앞 판(KAN-239)의 staging 전용 고지(동의한 테스터 계정만, 가명 세션, 보유 기간 끝날)는 지웠고, 환경별 블록 표식은 KAN-379(2026-12)에서 없앴다 | `prod 본문에 음성 저장 선택 동의 절이 있고 대상, 항목, 장소, 기간, 철회를 적는다`, `원본에 환경별 블록 표식이 없다`, `prod 본문은 원본 그대로 끝까지 게시되고 옛 테스트 환경 고지가 없다` |
| 음성 저장과 학습 활용 (선택 동의) | 보관 항목은 문항마다의 WAV와 라벨 파일(분석 작업 ID, 세션 ID, 문항 ID, 출신 지역 10개 권역 코드, 스크립트 키, 테스트 버전, 채점 버전, 음성 길이, 최종 분석 상태, AI 억양 원점수, 음질 코드, 모델 버전, AI 채점 버전, 오류 코드, 상관 ID, 동의 버전과 동의 시각, 저장 시각). ID는 가명화하지 않고 그대로 둔다 | KAN-269 결정. 라벨 필드가 늘거나 줄면 본문 목록과 계약 테스트의 항목 배열을 함께 고친다 | `prod 본문에 음성 저장 선택 동의 절이 있고…` |
| 음성 저장과 학습 활용 (선택 동의) | 앱 계정은 계정 내부 ID와 음성이 저장된 세션 ID를 잇는 연결 표를 두고, 세션 만료와 탈퇴 뒤에도 남긴다. 내부 ID만 담는다 | KAN-269 결정. 철회나 탈퇴 때 그 계정의 음성을 찾기 위한 표다. 계정의 개인정보 열은 탈퇴 때 파기한다(KAN-241) | `prod 본문에 음성 저장 선택 동의 절이 있고…` |
| 음성 저장과 학습 활용 (선택 동의) | 웹 익명 세션은 동의를 세션에 기록하고, 세션이 만료되면 저장된 음성을 특정인에게 귀속할 수 없어 개별 삭제 요청을 맞출 수 없다 | 웹 세션은 익명이고 30분 또는 완료 후 24시간 뒤 삭제된다(「테스트 세션」 행) | `prod 본문에 음성 저장 선택 동의 절이 있고…` |
| 음성 저장과 학습 활용 (선택 동의) | 보관 장소는 서울 리전의 S3 버킷, 버전 기록 켬, 저장 시 암호화, HTTPS 전용, 읽기는 모델 학습 담당자로 제한 | KAN-269 결정: 음성 전용 버킷 `accentury-voice-<account>`, prod 접두사 `prod/`(2026-12 계정 이전 때 옮긴 옛 `staging/` 접두사 객체도 있다). Terraform은 `infra/bootstrap/voice.tf`(버킷, 버전 관리, 암호화, TLS 강제와 GetObject 제한 정책)와 `infra/modules/fargate`(태스크 역할의 환경 접두 PutObject)다 | `prod 본문에 음성 저장 선택 동의 절이 있고…`, `데이터 소재지가 서울 리전이라고 적혀 있다` |
| 음성 저장과 학습 활용 (선택 동의) | 보유 기간은 「학습 목적 달성 시까지」이고 자동 만료가 없다 | KAN-269 결정. **이 문구는 잠정이다** - 개인정보 보호책임자의 검토를 기다린다(6절). 버킷에 수명주기 만료 규칙을 두지 않는다 | `1항 표의 보유 기간이 행마다 코드와 맞는다` (「음성 저장과 학습 활용 (선택 동의)」 행), `선택 동의가 5, 6, 7, 11, 12항에도 반영돼 있다` |
| 음성 저장과 학습 활용 (선택 동의) | 철회: 앱은 앱 안에서 철회하고 그 뒤의 녹음은 저장하지 않는다. 이미 저장된 음성은 13항 문의처로 요청하면 운영자가 처리한다 | KAN-269 결정. 저장된 음성의 처리는 운영자 수작업이다 | `prod 본문에 음성 저장 선택 동의 절이 있고…`, `선택 동의가 5, 6, 7, 11, 12항에도 반영돼 있다` |
| 분석 정보 (선택 동의하지 않은 응시) | 브라우저 웹과 앱(로그인 여부와 상관없이) 세션은 선택 동의하지 않아도 음성 문항의 분석 정보를 음성 없이 남긴다. 목적은 억양 분석 AI 모델의 개선과 출신 지역별 응시자 구성 파악이다. 항목은 선택 동의 건의 라벨에서 동의 버전과 동의 시각을 뺀 것이고 ID는 원문 그대로다. 계정 세션의 분석 정보에는 계정 식별자를 넣지 않는다 | 2026-10-06 사용자 결정 (KAN-274, 익명만), 2026-10-08 사용자 결정 (KAN-276, 계정 세션까지). 구현은 `HttpAnalysisDispatcher.keepTrainingSample`과 `S3TrainingSampleStore.saveLabelOnly`. 키는 `<환경>/_no-audio/<region>/...json`이고 음성 트리와 접두를 갈랐다. 합성 트래픽(배포 스모크) 세션은 남기지 않는다(`VoiceUploadService`) | `선택 동의하지 않은 응시의 분석 정보 보관이 적혀 있다`, `1항 표의 보유 기간이 행마다 코드와 맞는다` |
| 단어 답안 기록 | 레벨테스트 단어 답안마다 정오 기록(답안, 세션, 문항 식별자, 출신 지역, 테스트와 채점 버전, 고른 선택지, 정답, 정답 여부, 답한 시각)을 동의와 상관없이 남긴다. 목적은 단어 문항의 난이도 측정이고 보유 기간은 측정 목적 달성 시까지(만료 없음)다 | 2026-10-08 사용자 결정 (KAN-276). 구현은 `VocabAnswerService.keepSample`과 `S3VocabAnswerSampleStore`. 키는 `<환경>/_no-audio/<region>/<testVersion>/<sessionId>/<itemId>/<answerId>.json`. `gn-2026.10.2`와 그 뒤 버전, 실사용자 세션만 | `단어 답안 기록 절이 있고 대상, 항목, 장소, 기간이 코드와 맞는다` |
| 억양 학습 기록 (앱) | 로그인한 앱의 억양 학습에서 대사 카드 녹음마다 시도 기록(시도와 계정과 카드 식별자, 학습 콘텐츠 버전, 멱등 키, 분석 상태와 오류 코드, AI 원점수와 보여 준 점수, 올리고 내릴 음절, 음질 판정 코드, 모델과 채점 버전, 시각)을 남긴다. 목적은 채점 결과 제공, 직전 시도 비교, 진도 표시이고 보유는 탈퇴까지다. 녹음은 기록에 없다. 음성 저장에 동의한 계정의 학습 녹음만 음성 버킷 학습 트리에 남고(대응표는 `training_voice_owner`에 시도 id), 동의하지 않은 계정은 라벨 JSON도 남기지 않는다 | 2026-10-10 사용자 결정 (KAN-267). 구현은 `IntonationScoringService`, `IntonationAttemptLedger`, V13 `intonation_learning_attempt`, `LearningRecords.purge`(탈퇴), `S3LearningVoiceStore`(키 `<환경>/_learning/<region>/<contentVersion>/<cardId>/<attemptId>.wav|.json`) | `억양 학습 절이 있고 항목, 녹음 처리, 기간이 코드와 맞는다`, `1항 표의 보유 기간이 행마다 코드와 맞는다` |
| 단어 학습 기록 (앱) | 로그인한 앱의 단어 학습에서 세트 시도(시도와 계정과 세트 식별자, 학습 콘텐츠 버전, 문항 수와 맞힌 수, 시작과 완료 시각), 문항 답안(고른 보기, 정답 여부, 멱등 키, 시각), 틀린 낱말(문항 식별자, 틀린 횟수, 처음과 마지막 시각)을 남긴다. 목적은 채점과 해설, 복습, 진도 표시이고 보유는 탈퇴까지다 | 2026-10-11 사용자 결정 (KAN-268, 보관 기간). 구현은 KAN-265의 `WordLearningService`, V7 `word_set_attempt`, `word_attempt_answer`, `word_wrong_answer`, `LearningRecords.purge`(탈퇴) | `1항 표의 보유 기간이 행마다 코드와 맞는다` |
| 레벨테스트 최근 등급 (앱) | 로그인한 앱에서 끝낸 레벨테스트의 등급(코드, 이름, 순위, 전체 등급 수), 테스트와 채점 버전, 완료 시각을 계정당 1건 덮어쓴다. 점수는 남기지 않는다. 목적은 홈의 테스트 전후 표시와 학습 추천이고 보유는 탈퇴까지다 | 2026-10-11 사용자 결정 (KAN-268). 구현은 `CompletionService`(커밋 뒤 기록), `LevelTestRecords`, V14 `level_test_record`, `LearningRecords.purge`(탈퇴) | `1항 표의 보유 기간이 행마다 코드와 맞는다`, `1항에 계정 절이 있고 수집 항목과 목적과 보유 기간을 적는다` |
| 출석 기록 (앱) | 로그인한 앱에서 레벨테스트 완주, 단어 세트 완료, 억양 채점 완료 가운데 하나를 한 날짜(Asia/Seoul 자정 경계)를 계정당 하루 1행 남긴다. 무엇을 했는지와 시각은 남기지 않는다. 목적은 홈의 연속 출석 표시이고 보유는 탈퇴까지다 | 2026-10-14 사용자 결정 (KAN-286, 출석 범위와 KST 경계). 구현은 `LearningAttendance`(각 완료 커밋 뒤 기록), V16 `learning_attendance`, `LearningRecords.purge`(탈퇴) | `1항 표의 보유 기간이 행마다 코드와 맞는다`, `1항에 계정 절이 있고 수집 항목과 목적과 보유 기간을 적는다` |
| 학습 점수와 순위 (앱) | 로그인한 앱에서 억양 코스나 단어 세트를 끝내면 그날(Asia/Seoul 자정 경계)의 세트 적립 1행, 구간의 세트를 모두 끝내면 완주 보너스 1행, 계정의 총점 1행, 순위표 별명 1행을 남긴다. 점수는 학습 시도 기록에서 다시 계산하고, 순위는 조회할 때 총점에서 계산해 저장하지 않는다. 순위 화면에서 다른 이용자에게 보이는 값은 순위, 별명, 점수뿐이다. 별명은 서버가 정해 둔 낱말과 숫자를 난수로 이어 짓고 계정의 이름이나 닉네임을 읽지 않는다. 다시 뽑기는 하루 5번이다. 보유는 탈퇴까지다 | 2026-12-30 사용자 결정 (KAN-386 점수 규칙, KAN-387 자동 별명과 순위 범위). 구현은 `LearningPoints`(적립과 총점), `LearningPointPolicy`(점수 규칙), `LeaderboardAliases`와 `LeaderboardAliasWords`(별명), `Leaderboard`와 `LeaderboardResponse`(순위 조회와 응답 필드), `AccenturyProperties.Learning.ALIAS_REROLL_DAILY_LIMIT`, V24 `learning_point_grant`, `learning_point_level_bonus`, `learning_point_total`, V25 `leaderboard_alias`, `LearningRecords.purge`(탈퇴). 응답에 계정 값을 싣지 않는 것과 로그에 별명을 남기지 않는 것은 `LeaderboardApiTest.응답에는_순위와_별명과_점수만_있고_계정을_가리키는_값이_없다`가 붙든다 | `1항 표의 보유 기간이 행마다 코드와 맞는다`, `학습 점수와 순위 절이 있고 저장 항목이 표의 열과 맞는다`, `순위 화면에서 다른 이용자에게 보이는 값과 별명 규칙이 코드와 맞는다`, `1항에 계정 절이 있고 수집 항목과 목적과 보유 기간을 적는다` |
| 번역 기록 (앱) | 로그인한 앱의 번역 요청마다 요청 식별자, 요청 시각, 번역 방향(KAN-316), 입력 문장(길이 초과는 앞 100자만), 입력 길이, 번역 결과 문장, 결과 종류, 처리 시간, 모델 이름, 계정별 대체 식별자를 남긴다. 실패 요청도 남긴다. 목적은 번역 품질 개선과 이용 현황 분석, 보유는 기간 제한 없음이고 탈퇴하면 대응표 행을 지워 계정과의 연결을 끊는다. 입력과 출력은 로그에 남기지 않는다 | 2026-10-08 사용자 결정 (KAN-266). 구현은 `TranslationService`, `S3TranslationRecordStore.body`, `TranslationSubjects`(V12 `translation_subject`), `WithdrawalService`. 버킷 `accentury-translator-prompt-<account>`는 prod만(`translation_records_enabled`), 키 `translations/yyyy/MM/dd/<requestId>.json`(KST), 버전 관리 켬, 만료 없음, 읽기는 IAM 사용자 셋 | `사투리 번역기 절이 있고 구글 전송, 보관 항목, 장소, 기간, 탈퇴 처리가 코드와 맞는다` |
| 분석 정보 (선택 동의하지 않은 익명 응시) | 세션이 만료되면 특정 이용자와 이을 수단이 없어 개별 삭제 요청을 맞출 수 없다. 후기에 이메일을 적어 보낸 응시만 예외로, 후기에 함께 남는 세션 식별자로 찾을 수 있다. 선택 동의한 익명 세션의 음성도 같다 | `SessionFeedback`이 `session_id`와 `contact_email`을 1년 동안 함께 보관한다 (KAN-211). Codex 리뷰 지적으로 추가 (KAN-274) | `선택 동의하지 않은 익명 응시의 분석 정보 보관이 적혀 있다` |
| 테스트 세션 | 브라우저 웹과 로그인 없는 앱은 응시 전에 출신 지역을 선택 동의와 무관하게 묻고 세션에 기록한다. 웹은 응시마다, 앱은 한 번 묻고 기기에 저장한다 | 2026-10-06 사용자 결정 (KAN-274). 웹은 `App.tsx`의 `IntroRoute`(빌드 스위치 제거), 앱은 `needsAnonymousRegion`. 목적 문구는 계정 절의 출신 지역 항목과 같다 | `테스트 세션 절에 웹에서 출신 지역을 묻는다는 사실과 목적이 적혀 있다` |
| 머리말, 계정 | 앱에는 로그인 없이 이용하는 판과 로그인해 이용하는 판이 있고, 계정에 관한 내용은 로그인해 이용하는 판에만 적용된다 | 첫 스토어 심사는 로그인을 끈 빌드로 받는다 (App 레포 `LOGIN_ENABLED`, KAN-270, KAN-274) | `로그인 없이 이용하는 앱 판의 처리가 적혀 있다`, `앱이 로그인으로만 이용된다는 문장이 남아 있지 않다` |
| 음성 녹음 | 임시 파일 청소 기준 30분 | `ai/app/config.py:18`, `backend/src/main/resources/application.yml:167` (`upload.temp-retention: 30m`), `ai/app/tempstore.py:13,169-177` | `임시 파일 청소 기준 30분이 적혀 있다` |
| 음성 녹음 | 기기에도 파일로 남기지 않음 | `app/src/main/java/com/accentury/app/audio/WavWriter.kt:14-15` (업로드는 `toWavBytes`만 쓴다), `ios/AccenturyTests/RecordingFileLifecycleTests.swift:20` (`testAFullRecordEnqueueDiscardCycleLeavesNoWavOnDisk`) | — |
| 음성 녹음 | **선택 동의를 하지 않은 경우** DB와 S3에 저장 안 함 | 2026-09-01 팀 회의 결정은 KAN-269(2026-10-04)로 선택 동의를 하지 않은 응시에만 남았다. 엔티티에 오디오 컬럼 없음 (`backend/src/main/java/app/accentury/backend/session/TestSession.java`, `backend/src/main/java/app/accentury/backend/result/TestResult.java`, `backend/src/main/java/app/accentury/backend/vocab/VocabAnswer.java`) | `「음성을 저장하지 않는다」는 선택 동의를 하지 않은 경우로 한정돼 있다` |
| 계정 (앱) | 수집 항목은 `app_user`의 열 전부, 목적은 항목별, 보유는 **탈퇴까지** | `backend/src/main/resources/db/migration/V2__app_user.sql` (열 목록과 주석), `backend/src/main/java/app/accentury/backend/auth/AppUser.java`. 목적은 2026-09-29 사용자 결정(KAN-240): 이메일과 이름은 회원 식별과 문의 응대, 탈퇴 본인 확인 / 생년월일은 만 14세 미만 가입 제한 / 성별은 응시자 구성 파악과 서비스 개선 / 출신 지역은 응시 기록에 붙여 지역별 구성 파악과 억양 분석 개선. 코드에는 성별과 이름의 활용처가 아직 없다. 정리 잡이 없고 탈퇴(KAN-241)가 유일한 파기 경로다 | `1항 표의 보유 기간이 행마다 코드와 맞는다` (「계정 (앱)」 행), `1항에 계정 절이 있고 수집 항목과 목적과 보유 기간을 적는다` |
| 계정 (앱) | 필수 네 항목(이메일, 이름, 생년월일, 출신 지역)이 다 있어야 테스트를 시작한다. 성별은 선택 항목이라 없어도 시작한다 (KAN-328) | `AppUser.hasAllProfileFields`, `ProfileStatus`, 세션 생성의 403 `AUTH_PROFILE_INCOMPLETE` (`AuthApiTest.프로필이_미완료인_계정은_403이고_세션이_생기지_않는다`, `AuthApiTest.성별_없이_저장해도_COMPLETE이고_세션을_만들_수_있다`) | `1항에 계정 절이 있고 수집 항목과 목적과 보유 기간을 적는다` |
| 계정 (앱) | 계정 세션도 24시간 규칙 그대로이고 계정에 결과가 쌓이지 않음, 세션 출신 지역은 계정 값 | `test_session.user_id`(V2), `SessionService.create`가 계정 세션의 region을 계정에서 읽는다 (`AuthApiTest.Access_토큰으로_만든_세션은_계정에_귀속되고_출신지역은_계정의_값이다`) | `1항에 계정 절이 있고…` |
| 계정 (앱) | **서버 운영 로그에 세션과 계정의 대응을 남기지 않음** | `SessionService`의 `세션 생성` 로그가 `userId` 대신 `account=true|false`만 남긴다 (KAN-240). 로그인, 로그아웃, 프로필 저장 로그는 `userId`만 있고 `sessionId`가 없다 | `AuthApiTest.세션_생성_로그에_계정_id가_없고_계정_세션_여부만_남는다`, `1항에 계정 절이 있고…` |
| 게스트 계정 (앱) | 두는 정보는 계정 식별자와 방침 동의 시각, 방침 버전뿐이고 사투리 번역기만 쓴다 | `AppUser.guest` (IdP 값 없이 만든다), `GuestRequest` (동의 두 필드만 받는다), `@AuthenticatedUser(allowGuest = true)`가 붙은 핸들러는 번역, 내 계정, 로그아웃, 탈퇴뿐이다 (`GuestApiTest.게스트_토큰으로_로그인_계정_전용_API를_부르면_403이다`). 세션 생성은 `AccountTokens.forSession`이 403으로 막는다 | `1항에 게스트 계정 절이 있고 쓸 수 있는 기능, 두는 정보, 자동 파기, 발급 횟수가 코드와 맞는다` |
| 게스트 계정 (앱) | **30일 동안 이용하지 않으면 하루 안에 자동 파기**, 번역 연결 기록도 함께 | `GuestAccountRetention`이 6시간마다 살아 있는 Refresh가 없는 게스트를 `WithdrawalService.purgeGuest`로 지운다. 판정은 `refresh_token` 테이블(V23)에 그 계정의 만료되지 않은 행이 있는가이고, 발급과 회전마다 `auth.refresh-token-ttl: 30d` 뒤에 만료되는 새 행이 생긴다 (`GuestAccountRetentionTest`). KAN-382 전에는 Redis 사용자 색인 `rtuser:{id}`의 유무였다 | `1항 표의 보유 기간이 행마다 코드와 맞는다` (「게스트 계정 (앱)」 행), 위 게스트 절 테스트 |
| 게스트 계정 발급 횟수 (앱) | IP 해시별 하루 횟수를 **다음 날 오전 1시**까지, IP 원문은 두지 않음 | `GuestQuota` (`guest_issue_quota` 테이블(V23)의 키는 IP의 HMAC-SHA256과 KST 날짜, `expires_at`은 다음 날 01:00 KST(`EXPIRE_AT`)다. 날짜가 키라 다음 날에는 새 행으로 세고, 지난 행은 `ExpiredRowSweeper`가 만료 뒤 10분 안에 지운다. KAN-382 전에는 Redis 키 `gq:*`였다). 솔트 없는 해시는 IPv4 전수 대입으로 풀리므로 서버 비밀값(Access 토큰 서명 키에서 끌어낸 키)으로 HMAC을 낸다. IPv6는 앞 64비트를 한 IP로 센다 (`GuestApiTest.키에는_IP_원문도_솔트_없는_해시도_없다`). 상한은 `AccenturyProperties.Auth.GUEST_DAILY_LIMIT_PER_IP`이고 방침은 숫자를 적지 않는다 (`GuestApiTest.같은_IP의_하루_상한을_넘으면_429이고_다른_IP는_영향이_없다`) | `1항 표의 보유 기간이 행마다 코드와 맞는다` (「게스트 계정 발급 횟수 (앱)」 행), 위 게스트 절 테스트 |
| 로그인 토큰 | Refresh 해시와 계정 id만 **30일**, 로그아웃 시 패밀리 폐기 | `backend/src/main/java/app/accentury/backend/auth/RefreshTokens.java` 클래스 javadoc (`refresh_token` 테이블(V23)에 토큰 해시, 계정, 패밀리, 만료 시각(발급 뒤 30일)을 두고, 만료된 행은 `ExpiredRowSweeper`가 10분 안에 지운다. KAN-382 전에는 Redis `rt:{해시}` TTL 30일과 `rtfam:*`였다), `application.yml` `auth.refresh-token-ttl: 30d`, `AuthService.logout`. 앱 쪽 보관은 Android Keystore와 iOS 키체인 (`Accentury_App` 레포 `auth/AuthTokens.kt`의 `KeystoreTokenStore`) | `1항 표의 보유 기간이 행마다 코드와 맞는다` (「로그인 토큰」 행) |
| 테스트 세션 | 토큰은 해시값만 저장 | `backend/src/main/java/app/accentury/backend/session/TestSession.java:36,44-46` (44행 주석 「토큰 원문은 어디에도 저장하지 않는다」 + `token_hash` 컬럼뿐), KAN-9 | — |
| 테스트 세션 | 세션의 처음 수명은 30분 | `backend/src/main/resources/application.yml:114` (`session.ttl: 30m`), `backend/src/main/java/app/accentury/backend/session/SessionService.java:133` (`expiresAt = now.plus(properties.session().ttl())`) | `1항 표의 보유 기간이 행마다 코드와 맞는다` |
| 테스트 세션 | 미완주 세션은 만든 지 30분 뒤 만료 정리 | `backend/src/main/java/app/accentury/backend/session/SessionService.java:133,365-372` (`purgeExpired`가 `deleteByExpiresAtBefore`, 10분 주기), `backend/src/main/resources/db/migration/V1__baseline.sql:98,124,146` (`on delete cascade` — 어휘 답안·분석 작업·결과가 세션 행과 함께 지워진다. KAN-220 재베이스라인 뒤 행 번호) | 위와 같음 |
| 테스트 세션 | 완주 세션은 **완료 시점부터** 24시간 뒤 삭제 | `backend/src/main/resources/application.yml:128` (`analysis.retention: 24h`), `backend/src/main/java/app/accentury/backend/result/CompletionService.java:169-178` (`resultExpiresAt = 완료 시각 + retention` → `markCompleted`), `backend/src/main/java/app/accentury/backend/session/TestSession.java:140-157` (완료 시 세션 만료를 결과 만료로 다시 잡는다 — 토큰 수명도 함께 24시간이 된다) | 위와 같음 + `세션 보유 기간의 기준점이 「생성 시점」으로 되돌아가지 않았다` |
| 테스트 결과·어휘 답안 | 완료 시점부터 24시간 | `backend/src/main/java/app/accentury/backend/result/TestResultRetention.java:22,33-40` (`deleteByExpiresAtBefore` 60분 주기), `backend/src/main/java/app/accentury/backend/result/CompletionService.java:170-175` (`expiresAt`을 저장 시점에 확정), KAN-25·KAN-15 | 위와 같음 |
| 테스트 결과·어휘 답안 | 미완주 세션의 것은 세션과 함께 삭제 | `backend/src/main/resources/db/migration/V1__baseline.sql:98,124,146` (CASCADE, KAN-220 재베이스라인 뒤 행 번호), `backend/src/main/java/app/accentury/backend/session/SessionService.java:355-372` (`purgeExpired` 주석이 "하위 3테이블도 함께 지운다"를 명시) | 위와 같음 |
| 익명 통계 | 합계값만, 세션·IP·개인 점수 없음 | `backend/src/main/java/app/accentury/backend/analytics/DailyCounter.java:49-111` (엔티티의 컬럼 전부 — 일자·버전·트래픽 구분과 건수·점수 **합계**뿐이고 세션 id·IP·개별 점수 컬럼이 없다), KAN-106 | — |
| 익명 통계 | 카카오톡 공유 **전송 완료 수**를 일자·캠페인별 합계로만 쌓고 세션과 잇지 않음 | `backend/src/main/resources/db/migration/V1__baseline.sql:260-267` (옛 V7, KAN-220 재베이스라인으로 V1에 합쳐짐. `share_daily_counter`의 컬럼은 `stat_date`·`campaign`·`sent`뿐이고 250-254행 주석이 「세션과 연결하지 않는 것이 이 집계의 요구」를 적었다), `backend/src/main/java/app/accentury/backend/share/KakaoShareWebhookController.java:107` (본문에서 읽는 값은 `campaign` 하나 — 46-49행 주석 「채팅방 정보(CHAT_TYPE, HASH_CHAT_ID)는 읽지도 저장하지도 않는다」), `backend/src/main/java/app/accentury/backend/share/ShareCounters.java:48-55` (`recordSent`가 올리는 것은 일자·캠페인 카운터 1뿐), KAN-164 | `1항 표의 보유 기간이 행마다 코드와 맞는다` (「익명 통계」 행) |
| 공유 전송 알림 기록 | 카카오가 붙인 불투명 식별값만, **7일** 뒤 삭제 | `backend/src/main/resources/db/migration/V1__baseline.sql:269-273` (옛 V7. `share_webhook_receipt`는 `resource_id`·`received_at` 두 컬럼, 256-259행 주석이 「채팅방 해시·종류·세션 id·토큰·점수는 어디에도 저장하지 않는다」), `backend/src/main/java/app/accentury/backend/common/AccenturyProperties.java:249` (`@DefaultValue("7d") Duration receiptRetention`), `backend/src/main/resources/application.yml:237-241` (같은 값의 주석과 예시), `backend/src/main/java/app/accentury/backend/share/ShareWebhookReceiptRetention.java:36-40` (60분 주기 `purgeExpired`가 `now - retention` 이전을 지운다) | `1항 표의 보유 기간이 행마다 코드와 맞는다` (「공유 전송 알림 기록」 행) |
| 공유 전송 알림 기록 | 식별값이 **서버 운영 로그(14일)에도 남을 수 있음** | `backend/src/main/java/app/accentury/backend/share/KakaoShareWebhookController.java:109-110` (수신마다 `resourceId=`를 INFO로 남긴다 — 109행 주석이 「중복 콜백을 추적하는 유일한 단서」라 적었다), `backend/src/main/java/app/accentury/backend/share/ShareCounters.java:50` (중복 콜백도 같은 값을 남긴다), 보존은 「서버 운영 로그」 행과 같은 14일 | — |
| 익명 통계 | 재응시·만료로 되돌리지 않음 | `backend/src/main/java/app/accentury/backend/analytics/DailyCounter.java:33`, `backend/src/main/java/app/accentury/backend/analytics/AnalyticsCounters.java:45` (둘 다 "되돌리지 않는다"를 명시) | — |
| 접속 IP | 메모리에서만 세고 저장 안 함 | `backend/src/main/java/app/accentury/backend/common/FixedWindowRateLimiter.java:9,12,20` (`ConcurrentHashMap` 인메모리 윈도우), `backend/src/main/java/app/accentury/backend/common/ClientIps.java:52-58` (판정만 하고 반환) | — |
| 서버 운영 로그 | 14일 | `infra/modules/fargate/variables.tf:173-176` (`log_retention_days` 기본값 14) | `1항 표의 보유 기간이 행마다 코드와 맞는다` |
| 보안 로그 | 7일, 인증 헤더는 가림 | `infra/modules/waf/variables.tf:47-50` (기본값 7), `infra/modules/waf/main.tf:525,548,554` (샘플 저장 끔 + `redacted_fields`) | `1항 표의 보유 기간이 행마다 코드와 맞는다` |
| 이용 통계 이벤트 | 보존은 GA 설정에 따름 (기본값 2개월) | **미확인** — 콘솔 기본값이고 레포에 근거가 없다 (7항 참조) | — |
| 비정상 종료 로그 | 90일 | **미확인** — Crashlytics 콘솔 기본값이고 레포에 근거가 없다 (7항 참조). 수집 항목 자체는 KAN-33, `docs/wiki/analytics.md` §8 | `1항 표의 보유 기간이 행마다 코드와 맞는다` (표기가 90일인지만 붙든다) |
| 이용 후기 | 별점·본문·**회신 이메일(선택)**과 결과 스냅샷을 받고 **1년** 보관 | `backend/src/main/resources/db/migration/V1__baseline.sql:290-305` (옛 V12, KAN-220 재베이스라인으로 V1에 합쳐짐. 컬럼 전부 — 입력 셋과 스냅샷 다섯. 283-287행 주석이 「test_session에 FK를 걸지 않는다」와 그 이유를 적었다), `backend/src/main/java/app/accentury/backend/common/AccenturyProperties.java`의 `Feedback.retention` (`@DefaultValue("365d")`), `backend/src/main/resources/application.yml:179` (같은 값과 주석), `backend/src/main/java/app/accentury/backend/feedback/FeedbackRetention.java:36-43` (60분 주기 `purgeExpired`가 `created_at` 기준으로 지운다), KAN-211 | `1항 표의 보유 기간이 행마다 코드와 맞는다` (「이용 후기」 행)·`이용 후기 절이 있고 이메일이 선택·회신 전용이라고 적혀 있다` |
| 이용 후기 | 세션이 지워진 뒤에도 남고, 함께 남는 것은 **등급·테스트/점수 버전·이용 경로**뿐 | FK 없음 + 저장 시점 스냅샷 복사 (`V1__baseline.sql:290-308`(옛 V12, `session_feedback`)의 `tier_code`·`test_version`·`score_version`·`platform`·`traffic`, `FeedbackService.submit`의 스냅샷 단계). 세션·결과는 24시간(§5.5)이고 후기는 1년이라 두 수명이 독립이다 | 위와 같음 |
| 이용 후기 | **내부 알림에 이메일 주소를 싣지 않음** | `backend/src/main/java/app/accentury/backend/feedback/FeedbackSlackNotifier.java`의 `message` (연락처는 `있음`/`없음`만 붙인다 — javadoc이 「채널은 개발팀 전원이 보고 슬랙 무료 플랜은 지난 메시지를 지우지 않는다」를 근거로 적었다), 마지막 관문은 `backend/src/main/java/app/accentury/backend/common/LogMasking.java`의 `EMAIL` 패턴 | `후기 이메일이 내부 알림에 실리지 않는다고 적혀 있다` |
| 이용 후기 | 본문·이메일을 **로그에 남기지 않음** | `FeedbackService` 클래스 javadoc (§2.6), `LogMasking`의 `EMAIL`이 경로와 무관하게 한 번 더 가린다 | 위와 같음 (11항 몫) |
| 광고 | Google 개인정보처리방침에 따름 | 2026-09-07 팀 결정(광고 도입) + 2026-09-11 팀장 결정(사업자 = Google AdMob), KAN-196·KAN-197. 코드 배선은 KAN-196 2~4단계에서 완료 (`docs/wiki/ads-admob.md`) | `맞춤형 광고 절이 있고 동의·거부 방법이 적혀 있다` |

같은 항의 산문 부분은 위 행들의 풀이다. 「재응시하면 이전 세션과 결과를 즉시 삭제」는
`backend/src/main/java/app/accentury/backend/session/SessionService.java:28,87-88,201-203,245-247`과
`backend/src/main/java/app/accentury/backend/result/TestResultRepository.java:28`,
`backend/src/main/java/app/accentury/backend/vocab/VocabAnswerRepository.java:32`,
`backend/src/main/java/app/accentury/backend/analysis/AnalysisJobRepository.java:98`이 근거이며 KAN-107 소관이다.
「캠페인 코드 64자 이하」는 `backend/src/main/java/app/accentury/backend/session/CreateSessionRequest.java`가 붙든다.

### 2~14항

| 절 | 핵심 주장 | 근거 | 계약 테스트 |
|---|---|---|---|
| 2. 제3자 제공 | 광고 사업자 제공은 제3자 제공에 해당 | 광고 SDK가 자기 목적으로 처리하는 구조 — 2026-09-07 팀 결정, KAN-196 | — |
| 2. 제3자 제공 | 제공받는 자는 Google LLC (Google AdMob, Google AdSense), 보유 기간은 Google 개인정보처리방침에 따름 | 2026-09-11 팀장 결정 (KAN-196 1단계) + 2026-09-13 웹 사업자 확정 (KAN-197 1단계). 둘 다 Google LLC라 행을 나누지 않고 제공받는 자·제공 항목에 웹 몫을 더했다 — 4항과 같은 이유다. 그래서 KAN-196이 붙들던 「Google LLC (Google AdMob)」 정확 일치를 부분 일치로 완화했다. 이 자리는 2026-09-11 전까지 「확정 후 기재」였다 | `2항 제3자 제공 표와 10항 광고 절에 Google AdMob이 적혀 있다`·`브라우저 웹의 광고 사업자 Google AdSense가 2·4·8·10항에 적혀 있다`·`「확정 후 기재」 자리표시자가 남아 있지 않다` |
| 2. 제3자 제공 | 위탁·공유는 제3자 제공이 아님 | 3항(위탁)과 9항(이용자 선택 공유)의 구분 | — |
| 3. 위탁 | AWS 서울 리전(ap-northeast-2) | `infra/envs/prod/terraform.tfvars:3` | `데이터 소재지가 서울 리전이라고 적혀 있다` |
| 3. 위탁 | Google LLC(Firebase Analytics·Crashlytics) | KAN-33, `docs/wiki/analytics.md` | — |
| 3. 위탁 | AWS 행의 위탁 업무에 「로그인 토큰 저장소」(ElastiCache Redis)를 더했다 | 처음 근거는 `infra/envs/*/main.tf`의 `redis_host` (모듈 `data`), 서울 리전이었다. KAN-382부터 로그인 토큰과 두 횟수 카운터는 ElastiCache가 아니라 RDS의 `refresh_token`, `guest_issue_quota`, `translation_quota` 테이블(V23)이다. 같은 AWS 서울 리전이라 위탁받는 자와 장소는 그대로다 |- |
| 2. 제3자 제공 | Google LLC(Gemini API)에 번역기 입력 문장을 제공한다. 구글이 자기 제품 개선에도 쓸 수 있어 위탁이 아니라 제3자 제공으로 적었다 | Gemini API 무료 등급 약관(2026-10-08 KAN-266 결정에서 수용). 호출은 `GeminiDialectTranslator` | `사투리 번역기 절이 있고 구글 전송, 보관 항목, 장소, 기간, 탈퇴 처리가 코드와 맞는다` |
| 2. 제3자 제공 | 순위 화면에서 별명과 학습 점수와 순위가 로그인한 다른 이용자에게 보인다는 것을 맺음 문단에 적었다. 제공 표의 행으로는 넣지 않았다 - 보이는 값이 서버가 지은 별명과 점수뿐이라 그것만으로는 누구인지 알 수 없고, 받는 쪽이 사업자가 아니라 같은 서비스의 이용자다. 이 분류는 6절의 확인 항목이다 | 2026-12-30 결정 (KAN-387). 응답 필드는 `LeaderboardResponse` | `순위 화면에서 다른 이용자에게 보이는 값과 별명 규칙이 코드와 맞는다` |
| 3. 위탁 | AWS 행의 위탁 업무에 「사투리 번역기의 번역 기록 저장소」를 더했다 | `infra/envs/*/main.tf`의 `aws_s3_bucket.translation_records` (prod만), 서울 리전 | 위와 같음 |
| 4. 국외 이전 | Google LLC(Gemini API)로 번역기 입력 문장이 이전된다. 기존 Google `<dl>`과 따로 한 벌을 두었다 - 같은 회사지만 이전 시기(번역 요청 때 서버가 전송), 항목, 목적(제품 개선 이용 포함), 기간(Gemini API 약관)이 달라 합치면 각 항목이 흐려진다 | `GeminiDialectTranslator` (`generativelanguage.googleapis.com`), KAN-266 | 위와 같음 |
| 3. 소셜 로그인 제공자 | 제공자 넷(구글, 카카오, 네이버, 애플 iOS만)과 제공자별로 받는 항목. 제공자는 수탁자가 아니고, 서버는 토큰 확인만 하며 이용자 정보를 보내지 않는다 | `backend/src/main/java/app/accentury/backend/auth/GoogleIdpVerifier.java` (`sub`, 확인된 `email`, `name`, `picture`), `AppleIdpVerifier.java` (`sub`, `email`, 최초 1회 `user.name`, 릴레이 주소 `privaterelay.appleid.com`을 그대로 둔다), `KakaoIdpVerifier.java` (`is_email_valid`와 `is_email_verified`가 둘 다 참일 때만 이메일, 이름, 닉네임, 프로필 이미지, 양력일 때만 생년월일. 성별은 읽지 않는다(KAN-328)), `NaverIdpVerifier.java` (이메일, 이름, 생년월일, 닉네임, 프로필 이미지. 휴대전화 번호와 성별(KAN-328)은 읽지 않는다). 명세서 §3.9 「IdP별 검증」 표. 티켓(KAN-240)이 3항에 두라고 해서 위탁 표 아래 별도 절로 뒀다 | `3항에 로그인 제공자 넷과 받는 정보, 애플 전달용 이메일이 있다` |
| 4. 국외 이전 | 이전 대상은 이용 통계, 오류 로그, 광고 관련 항목이고 이전받는 자는 전부 Google LLC | 음성, 세션, 결과는 서울 리전 (`infra/envs/prod/terraform.tfvars:3`), Google(Firebase, GA, AdMob)만 국외 | `데이터 소재지가 서울 리전이라고 적혀 있다` |
| 4. 국외 이전 | 광고 관련 항목은 기존 Google LLC `<dl>`에 합쳐 적었다 — 이전받는 자에 Google AdMob·Google AdSense, 이전되는 항목에 10항의 광고 항목(앱의 광고 식별자 또는 웹의 광고 쿠키), 이용 목적에 맞춤형 광고 표시·성과 측정 | AdMob도 AdSense도 Google LLC라 이전받는 자·국가·방법이 Firebase와 같다. 별도 행을 만들면 같은 사업자를 두 번 고지하게 된다 (2026-09-11 KAN-196 1단계, 웹 몫은 2026-09-13 KAN-197 1단계). 이 자리는 그 전까지 「확정 후 기재」였다 | `4항 국외 이전에 광고 항목이 들어 있다`·`브라우저 웹의 광고 사업자 Google AdSense가 2·4·8·10항에 적혀 있다` |
| 4. 국외 이전 | **이용 후기와 번역 신고는 Slack Technologies, LLC (미국)로 이전된다.** 번역 신고는 신고한 원문과 번역 결과, 번역 방향, 계정 식별자의 앞 8자리가 간다 (`TranslationReportSlackNotifier.message`, KAN-343). Google `<dl>`과 나란히 별도 `<dl>` 한 벌. 이전 항목은 후기 내용·별점·등급·테스트/점수 버전·이용 경로이고 **이메일 주소는 가지 않는다**. 보유는 Slack 워크스페이스 보존 정책(무료 플랜 기준 최근 90일 열람) | `FeedbackSlackNotifier`가 커밋 뒤 채널 `#feedback`으로 올린다. **국외 이전으로 분류한 판단**: 후기 본문은 이용자가 자유 서술한 내용이라 개인정보가 섞일 수 있고(이름·연락처를 본문에 적는 사람이 있다), 받는 쪽이 미국 사업자다. 「가능성」만으로 고지하는 쪽을 고른 것은 안 적었다가 실제로 섞인 날 되돌릴 방법이 없기 때문이다 — 무료 플랜은 지난 메시지를 지우지 않는다. **대안(3항 위탁에 두는 안)을 쓰지 않은 이유**: 위탁은 우리 목적의 처리를 맡기는 것이고 Slack은 메시지를 우리 대신 처리하는 것이 아니라 **전달·보관할 뿐**이다. 게다가 3항에 두면 「처리 장소: 미국 등 국외」 한 줄로 끝나 이전 항목·목적·기간이 드러나지 않는다 — Firebase가 3항과 4항에 **둘 다** 적힌 것과 같은 이유로 4항이 본 자리다. Google 행과 합치지 않은 것은 사업자가 다르기 때문이다(AdMob·AdSense를 합친 근거가 「둘 다 Google LLC」였다). 2026-09-15 결정, KAN-211 | `이용 후기 절이 있고 이메일이 선택·회신 전용이라고 적혀 있다` (4항 Slack 조각) |
| 4. 이용 통계 이벤트 | 수집 항목 목록 | `web/src/analytics/events.ts:71` (`AnalyticsEvent` 유니온이 이름·파라미터의 정본), `docs/wiki/analytics.md` §1 | — |
| 4. 이용 통계 이벤트 | 응시 구분 무작위 키는 탭을 닫으면 사라짐 | `web/src/analytics/testId.ts:21-23,93` (`sessionStorage`) | — |
| 4. 이용 통계 이벤트 | 세션 id·토큰·문항·점수 원값을 싣지 않음 | `docs/wiki/analytics.md` §3 「익명 규칙」, `web/src/analytics/events.ts` | — |
| 4. 이용 통계 이벤트 | 광고 식별자를 쓰지 않음 (Android·iOS·웹 각각) | `app/src/main/AndroidManifest.xml:43-49` (`google_analytics_adid_collection_enabled=false`, 개인화 신호 false), `ios/Accentury/Analytics/FirebaseEventSink.swift:23-32` (`FirebaseAnalyticsCore`로 계측 라이브러리 안에서만 AdSupport·ATT를 배제 — KAN-196 4단계부터 AdMob SDK가 AdSupport·ATT를 링크하므로 「바이너리에 없다」는 더는 사실이 아니고, 계측이 IDFA를 안 읽는다는 것만 지킨다, `docs/wiki/ads-admob.md` §7.1), `web/src/analytics/ga4.ts:75-81` (`allow_google_signals:false`, `allow_ad_personalization_signals:false`) | — |
| 4. 비정상 종료 로그 | 스택·기기·OS·앱 버전, 사용자 ID 없음 | KAN-33, `docs/wiki/analytics.md` §3 「크래시 리포트에도 같은 규칙이 선다」 | — |
| 5. 파기 | 학습 점수(세트 적립, 완주 보너스, 총점)와 순위표 별명은 탈퇴 트랜잭션에서 지운다. 총점 행이 없으면 순위표에 없으므로 탈퇴한 계정은 다음 조회부터 순위표에 없다 | `WithdrawalService.destroy`가 부르는 `LearningRecords.purge`가 `LearningPoints.purge`와 `LeaderboardAliases.purge`를 부른다 (`LearningPointsApiTest.탈퇴하면_적립_기록과_총점이_남지_않고_탈퇴한_계정에는_적립하지_않는다`, `LeaderboardApiTest.탈퇴하면_순위표에서_바로_빠지고_별명이_남지_않는다`) | `학습 점수와 순위 절이 있고 저장 항목이 표의 열과 맞는다`, `순위 화면에서 다른 이용자에게 보이는 값과 별명 규칙이 코드와 맞는다` |
| 5. 파기 | 번역 신고 기록은 1년 뒤 정리 잡이 지우고, 탈퇴와 게스트 계정 파기는 그 전에도 계정 식별자를 비운다 | `TranslationReportRetention`(`AccenturyProperties.Translation.REPORT_RETENTION` 365일, 경계는 미만), `WithdrawalService.destroy`가 부르는 `TranslationReports.unlink` (`TranslationReportApiTest.보존_기간이_지난_신고만_지운다`, `탈퇴하면_신고는_남고_계정_연결만_끊긴다`) | `1항 표의 보유 기간이 행마다 코드와 맞는다` (「번역 신고 기록 (앱)」 행), `탈퇴 경로가 앱 안이고…` |
| 5. 파기 | 계정은 탈퇴 시 지체 없이 파기, 탈퇴는 앱 안에서 하고 앱을 쓸 수 없으면 6항 요청을 운영자가 처리. 로그인 토큰은 30일 또는 로그아웃 시 폐기. 첫 문단의 「자동으로」에 탈퇴 요청 처리 예외를 달았다 | 탈퇴는 KAN-241 (`POST /v0/users/me/withdrawal`, 명세서 §3.14). 수작업 삭제는 `test_session.user_id`의 FK가 NO ACTION이라 그 계정의 세션 귀속을 먼저 끊거나(`update test_session set user_id = null`) 24시간 뒤 세션이 지워진 다음에 `app_user` 행을 지운다 | `5, 6, 7, 12항이 계정 기준으로 다시 쓰였다` |
| 5. 파기 | 파기 시점 여섯 가지 | 1항의 근거를 그대로 반복한다 (음성 즉시·30분, 미완주 세션 30분, 완주 세션 완료 후 24시간, 재응시 즉시, 공유 전송 알림 식별값 7일, 로그 14일/7일) | `음성은 분석 직후…`·`임시 파일 청소 기준 30분…`·`세션·결과 보유 기간 24시간…` |
| 6. 정보주체 권리 | **탈퇴는 앱 안에서 한다** (「설정」 화면의 「계정」 아래 「회원 탈퇴」). 탈퇴 때 카카오와 애플은 제공자 연결 해제를 요청하고, 네이버는 앱이 탈퇴 요청에 토큰을 싣는 버전부터다. 구글은 서버가 끊을 수단이 없어 이용자가 직접 끊는다 | 서버 탈퇴는 KAN-241(`POST /v0/users/me/withdrawal`, 명세서 §3.14), 앱 화면은 App 레포 `auth/SettingsScreen.kt`와 `Auth/SettingsScreen.swift`(KAN-251). 연결 해제는 `WithdrawalService`가 커밋 뒤에 부르는 `AppleTokenRevoker`와 `IdpUnlinker`(KAN-343)이고 실패해도 탈퇴는 성공이다 (`IdpUnlinkerTest`, `AuthApiTest.카카오와_네이버_계정은_연결_해제를_시도하고_미설정이면_WARN만_남기고_탈퇴한다`) | `탈퇴 경로가 앱 안이고 제공자 연결 해제와 번역 신고 기록이 코드와 맞는다` |
| 6. 정보주체 권리 | 앱을 쓸 수 없는 경우의 대안: 열람, 정정, 삭제, 탈퇴를 13항 이메일로 요청. 제공자를 적어 계정 이메일로 요청, 계정 이메일과 대조해 본인 확인 뒤 삭제하고 회신 | 2026-09-29 사용자 결정(KAN-240, 보호책임자 이메일 요청). 앱 안 탈퇴가 나온 뒤에는 대안 경로다(KAN-343). 처리는 DB 직접 조회다 (`app_user`를 `provider`와 `email`로 찾는다. 이메일은 유일 제약이 없어 제공자까지 받아야 한 행으로 좁혀진다). 계정 이메일로 보낼 수 없는 경우(애플 전달용 주소는 등록한 발신 도메인만 받아 우리 Gmail로는 오가지 못한다, 추가 정보 전에 멈춘 계정은 `email`이 null이다)는 「방법을 따로 안내」로만 적었다. 실제 확인 수단은 정하지 않았다 (6절 팀 확인). Codex 리뷰 P2 반영 | `5, 6, 7, 12항이 계정 기준으로 다시 쓰였다` |
| 6. 정보주체 권리 | 브라우저 웹에는 특정 이용자의 정보를 지목할 수단이 없음 | 웹 세션은 익명 (`TestSession.userId`가 null, 웹은 로그인을 부르지 않는다, 명세서 §2.1) |- |
| 6. 정보주체 권리 | 탭을 닫으면 세션 토큰·응시 키는 사라지고, 진행 기록은 결과 화면 진입에서 지워진다 | `web/src/session/webSession.ts`·`web/src/analytics/testId.ts:21-23` (`sessionStorage`) 대 `web/src/progress/progressSnapshot.ts` (`localStorage`, 키 `accentury:progress:<sessionId>`). 삭제 배선은 `web/src/App.tsx`의 `ResultRoute`(`clearSnapshot`)와 `IntroRoute`(`sweepSnapshots` — 결과까지 못 간 응시의 잔여 키) 두 자리다 (KAN-198) | `진행 기록의 삭제 시점이 적혀 있다` |
| 6. 정보주체 권리 | **후기에 이메일을 적은 경우에는 그 주소로 13항 문의처에 열람·삭제를 요청할 수 있다** | 첫 문단의 전제(「개인을 알아볼 수 있는 값이 없습니다」)를 이 티켓이 부분적으로 깬다 — 회신 이메일이 계정 없는 서비스에서 이용자를 **지목할 수 있는 유일한 값**이다. 전제를 지우지 않고 예외를 목록 뒤에 더한 것은 나머지 데이터(세션·결과·통계)에는 여전히 지목 수단이 없기 때문이다. **처리 절차는 운영자 수작업이다**: 요청받은 주소로 `session_feedback.contact_email`을 조회해 해당 행을 삭제한다. 관리자 조회 API가 없어 DB 직접 조회이고, 자동화는 이월했다 ([`feedback.md`](feedback.md) §10). 2026-09-15 결정, KAN-211 | `이용 후기 절이 있고 이메일이 선택·회신 전용이라고 적혀 있다` (6항 「삭제」·「13항」 조각) |
| 7. 만 14세 미만 | 앱은 생년월일로 만 14세 미만 가입을 거절하고 그 생년월일을 저장하지 않음. IdP가 준 생년월일은 계정을 만들기 전에 거절 | `UserService.updateProfile` (저장 전 `ProfileRules.age` 검사, 400 `AUTH_UNDER_AGE`), `AuthService.rejectUnderAge` (로그인 단계, `findOrCreate` 전), `AuthServiceUnderAgeTest`, `AuthApiTest.만_14세_미만은_400이고_생년월일도_남지_않는다` | `5, 6, 7, 12항이 계정 기준으로 다시 쓰였다` |
| 7. 만 14세 미만 | 아동 대상 아님, 마켓에도 그렇게 등록 | `Accentury_App` 레포 `docs/wiki/play-store-listing.md` §6 (타겟 연령 18세 이상, 2026-09-22 등록. KAN-174는 App PR #5로 2026-09-24 병합) | — |
| 7. 만 14세 미만 | 아동에게 맞춤형 광고 미표시 | 2026-09-07 팀 결정. 아동 대상 아님을 유지하고 AdMob SDK의 아동 대상 플래그는 off — KAN-196 3단계(Android `AdsController.initialize`, `TAG_FOR_CHILD_DIRECTED_TREATMENT_FALSE`)·4단계(iOS `AdsController.start`, `tagForChildDirectedTreatment = false`)에서 완료, `docs/wiki/ads-admob.md` §6·§7.1 | — |
| 8. 자동 수집 장치 | 웹에는 GA4 태그가 쿠키를 저장 | `web/src/analytics/ga4.ts:75-81` — `config`에 쿠키를 끄는 옵션이 없다(기본 동작이 쿠키 설정) | — |
| 8. 자동 수집 장치 | 앱 WebView에는 웹 태그(GA4·AdSense)를 깔지 않음 | `web/src/main.tsx:28` — `isStandaloneWeb`일 때만 `installGa4Tag()`. 광고 태그도 **같은 게이트**를 쓰되 자리가 다르다 (KAN-197 3단계, 2026-09-13): `web/src/ads/AdSlot.tsx`가 슬롯을 마운트할 때 판정한다 (근거는 `docs/wiki/ads-web-adsense.md` §2.1). GA4는 이중 계측 때문이고 AdSense는 앱 WebView 내 웹 광고 태그가 정책상 허용되지 않기 때문이다 (같은 문서 §2). 그래서 WebView allowlist에 광고 도메인을 넣지 않는다 | `AnalysisWaitingScreen.test.tsx`의 `앱 WebView 안에서는 웹 광고 태그가 설치되지 않는다 (KAN-197 AC)` |
| 8. 자동 수집 장치 | 진행 기록은 브라우저 저장소에 두되 결과 화면 진입에서 지우고, 끊긴 응시의 기록은 다음 인트로 진입에서 걷는다 | `web/src/progress/progressSnapshot.ts` (키 `accentury:progress:<sessionId>`, `defaultSnapshotStorage`가 `window.localStorage`), `web/src/App.tsx` `ResultRoute`의 `clearSnapshot`·`IntroRoute`의 `sweepSnapshots`. 복원에 실패한 스냅샷(형태 손상·버전 불일치·재생 거부)도 `restoreProgress`가 그 자리에서 버린다 (KAN-198) | `진행 기록의 삭제 시점이 적혀 있다` |
| 8. 자동 수집 장치 | 세션 토큰·응시 키는 탭 저장소 | `web/src/session/webSession.ts`, `web/src/analytics/testId.ts:21-23` (`sessionStorage`) | — |
| 8. 자동 수집 장치 | 앱의 광고 SDK가 광고 식별자를 사용 | 2026-09-07 팀 결정, 사업자는 Google AdMob (2026-09-11). 코드 배선은 KAN-196 2~4단계에서 완료 (`docs/wiki/ads-admob.md` §4) | — |
| 8. 자동 수집 장치 | 브라우저 웹에는 Google AdSense 광고 태그도 설치되며 광고 쿠키를 저장한다. 거부하면 관심사 추정에 쓰지 않고 빈도 제한·집계 보고·부정 사용 방지에만 쓴다. 차단·삭제 방법은 GA4 쿠키와 같다 | 2026-09-13 팀장 결정 (KAN-197 1단계). 8항은 「쿠키를 심는 장치」를 묻는 절이라 광고 쿠키가 10항에만 있으면 빠진 고지가 된다. 비맞춤에서도 쿠키를 계속 쓰는 것은 Google 「맞춤 광고 및 맞춤 설정되지 않은 광고」 — 빈도 제한과 집계된 광고 보고에 쓴다고 적혀 있다 (https://support.google.com/adsense/answer/9007336). 태그 설치는 KAN-197 3단계 (`docs/wiki/ads-web-adsense.md` §4) | `브라우저 웹의 광고 사업자 Google AdSense가 2·4·8·10항에 적혀 있다` |
| 9. 공유 기능 | payload에 점수·세션·음성이 없음 | `app/src/main/java/com/accentury/app/bridge/SharePayload.kt:28-31` (필드는 `imageUrl`·`text`·`webTestUrl` 셋), `web/src/share/shareResult.ts:57-59` (payload 필드가 `imageUrl`·`text`·`webTestUrl` 셋뿐, KAN-30 요구) | — |
| 9. 공유 기능 | 링크를 받은 사람은 자기 테스트를 시작 | `docs/wiki/app-links.md` §1 — 링크가 읽는 쿼리는 `c` 하나뿐 | — |
| 9. 공유 기능 | 전송 완료 알림(웹훅)에서 남기는 것은 전송 건수와 식별값뿐 | `backend/src/main/java/app/accentury/backend/share/KakaoShareWebhookController.java:100-112`(핸들러가 하는 일은 인증·중복 판별·카운터 1 증가 셋), `backend/src/main/resources/db/migration/V1__baseline.sql:259` (옛 V7. 「채팅방 해시(HASH_CHAT_ID), 채팅방 종류, 세션 id, 토큰, 점수는 어디에도 저장하지 않는다」), KAN-164 | — |
| 9. 공유 기능 | 웹훅 검증은 Admin 키 일치 확인 (서명 없음) | `backend/src/main/java/app/accentury/backend/share/KakaoWebhookAuth.java:96-112` (상수 시간 비교), 키 값은 로그에서 가려진다 (`backend/src/main/java/app/accentury/backend/common/LogMasking.java`의 `KAKAO_AK`·`NAMED_SECRET`) | — |
| 10. 광고 | 광고 절이 존재하고 동의·거부 경로가 있음 | 2026-09-07 팀 결정, KAN-196·KAN-197 | `맞춤형 광고 절이 있고 동의·거부 방법이 적혀 있다` |
| 10. 광고 | 「광고와 추적이 없습니다」는 이제 거짓 | 같은 결정으로 삭제한 문장. 되살아나는 것을 테스트가 막는다 | `"광고와 추적이 없습니다"가 남아 있지 않다` |
| 10. 광고 | 앱의 사업자는 Google LLC의 Google AdMob. 앱의 광고 자리는 분석 대기 중 전면 광고와 재응시 전 보상형 광고 둘 | 2026-09-11 팀장 결정 (KAN-196 1단계). 이 자리는 그 전까지 「확정 후 기재」였다 | `2항 제3자 제공 표와 10항 광고 절에 Google AdMob이 적혀 있다` |
| 10. 광고 | 브라우저 웹의 사업자는 같은 회사의 Google AdSense. 자리는 분석 대기 배너 1개뿐이고 **웹의 재응시에는 광고가 없다**. 처리 항목에 광고 쿠키와 브라우저 종류·버전이 는다 | 2026-09-13 팀장 결정 (KAN-197 1단계) — AdMob이 웹을 지원하지 않는다. 한 절이 앱·웹을 함께 말하므로 「보상형 광고를 끝까지 보신 뒤에 재응시」가 웹에도 걸리는 것처럼 읽히면 안 된다. 배선은 KAN-197 3~4단계 (`docs/wiki/ads-web-adsense.md` §5) | `브라우저 웹의 광고 사업자 Google AdSense가 2·4·8·10항에 적혀 있다` |
| 10. 광고 | 동의는 앱 첫 실행 때 동의 시트로 받고, 철회는 인트로 하단 개인정보처리방침 링크(KAN-177) 옆의 맞춤형 광고 링크에서 한다 | 2026-09-11 팀장 결정. UI는 KAN-196 2단계 웹 동의 시트(`webview-bridge.md` §8), 저장은 3·4단계 네이티브. 이 자리는 그 전까지 「도입 시 위치 확정」이었다 | `「확정 후 기재」 자리표시자가 남아 있지 않다` |
| 10. 광고 | 브라우저 웹도 첫 화면의 같은 안내 시트로 묻되 **선택은 브라우저 저장소**에 둔다. 철회는 같은 인트로 링크, 브라우저 쿠키 차단·삭제, Google 광고 설정(https://adssettings.google.com) 셋 | 2026-09-13 팀장 결정 (KAN-197 1단계). 시트는 같은 컴포넌트이고 문안 중 사업자·수집 항목만 갈린다 — `web/src/ads/adConsentText.ts`의 `AdVendor` (`docs/wiki/ads-web-adsense.md` §3). 브리지가 없는 실행이라 네이티브 저장소에 닿을 길이 없다 (`webview-bridge.md` §8.1). 저장 배선은 KAN-197 2단계에서 끝났다 (2026-09-13) — 키 `accentury:adConsent`, `web/src/ads/webAdConsentStore.ts`. 시트와 철회 링크는 **광고 ID가 든 브라우저 빌드**에만 뜬다 (팀 결정 2026-09-13, PR #109 리뷰 — `web/src/ads/adConsent.ts`의 `resolveAdConsentSource`가 `adSenseIdsFromEnv`를 함께 본다). 이 행의 방침 문장은 그대로 참이다: 광고가 나가는 웹의 서술이고, 광고가 없는 빌드는 그 절이 말하는 대상이 아니다 | `브라우저 웹의 광고 사업자 Google AdSense가 2·4·8·10항에 적혀 있다` |
| 10. 광고 | 거부 시 맞춤형이 아닌 일반 광고만. 이때 광고 식별자는 관심사 추정에는 쓰지 않고 빈도 제한·집계 보고·부정 사용 방지에만 쓴다. iOS ATT 거부 시 IDFA 미사용 | AdMob 비개인화 광고 요청(npa) — KAN-196 3단계(Android `AdRequests.kt`)·4단계(iOS `AdRequests.swift`)에서 배선 완료. npa=1은 식별자 전송을 막는 플래그가 아니다 — Google 「맞춤 광고 및 맞춤 설정되지 않은 광고」: 비맞춤 광고도 빈도 제한·집계 광고 보고·사기 및 악용 방지에 쿠키·모바일 광고 식별자를 쓴다 (https://support.google.com/admob/answer/7676680). 1단계 초안의 「광고 식별자 대신 IP 주소와 기기 정보」는 그래서 거짓이었고 리뷰 P1-4(2026-09-11)에서 고쳤다 | `맞춤형 광고 절이 있고 동의·거부 방법이 적혀 있다`·`비맞춤 광고에서 「광고 식별자 대신」이라고 적지 않는다` |
| 10. 광고 | 보유 기간은 Google 개인정보처리방침, 국외 이전은 4항 | Google LLC는 국외 사업자. 방침 링크는 4항의 `https://policies.google.com/privacy`와 같다 | — |
| 11. 안전성 확보 | HTTPS, 토큰 해시, 임시 파일 최소 권한, 로그 비식별, WAF, 관리자 토큰 | `backend/src/main/java/app/accentury/backend/session/TestSession.java:45-46`, `ai/app/tempstore.py:6-16`, `infra/modules/waf/main.tf:548,554`, `backend/src/main/java/app/accentury/backend/common/AccenturyProperties.java:29` (admin 시크릿) | — |
| 11. 안전성 확보 | 계정의 이메일, 이름, 생년월일과 로그인 토큰 원문을 로그에 남기지 않고, 로그에 세션과 계정의 대응을 남기지 않음. 로그인 토큰은 해시만 저장 | 명세서 §2.6 (KAN-223), `LogMasking`의 `rt_`와 JWT 패턴, `AuthApiTest.로그에_이메일_이름_토큰_원문이_남지_않는다`, `AuthApiTest.세션_생성_로그에_계정_id가_없고_계정_세션_여부만_남는다` |- |
| 11. 안전성 확보 | 후기의 이메일은 로그와 내부 알림에 남기지 않음 | `FeedbackService` javadoc (§2.6), `FeedbackSlackNotifier.message` (연락처는 유무만), `LogMasking`의 `EMAIL` 패턴이 마지막 관문 | `후기 이메일이 내부 알림에 실리지 않는다고 적혀 있다` |
| 12. 동의 방식 | 앱은 첫 로그인에서 방침 동의를 받고(동의 체크 전에는 로그인 버튼 비활성), 서버가 동의 시각과 버전을 계정에 기록. 서버는 게시 중인 버전만 받는다 | `AuthService.findOrCreateOnce` (가입 시 `privacyConsent`가 true이고 `privacyPolicyVersion`이 `AccenturyProperties.Auth.privacyPolicyVersion`과 정확히 같을 때만 계정 생성, 아니면 400 `AUTH_CONSENT_REQUIRED`), `AuthApiTest.방침_버전이_게시_중인_버전과_다르면_400이고_계정이_생기지_않는다`. 로그인 화면은 KAN-224 (`Accentury_App` 레포) | `5, 6, 7, 12항이 계정 기준으로 다시 쓰였다` |
| 12. 동의 방식 | 웹은 동의 화면을 따로 두지 않되 광고는 별도 동의 | KAN-2 「동의 화면 범위 제외」 결정 + 2026-09-07 광고 결정의 부분 번복 (6항 참조) |- |
| 12. 동의 방식 | **후기의 회신 이메일은 이용자가 직접 적는 선택 입력이고, 시트 안내 + 방침 링크를 읽은 뒤의 [보내기]를 동의로 본다** | 수집 고지는 입력칸 옆에 있다 — `web/src/feedback/feedbackText.ts`의 `FEEDBACK_EMAIL_HINT`(「답변을 원하시면 적어 주세요. 후기 확인에만 쓰고 다른 데 쓰지 않아요.」)와 그 아래 `FEEDBACK_DETAIL_LEAD` + `legal/PrivacyPolicyLink`. 광고 동의처럼 별도 시트를 세우지 않은 이유: 이메일은 **안 적으면 수집이 없는** 선택 입력이라, 적는 행위 자체가 의사 표시다. 12항 첫 문단의 「동의 화면을 따로 두지 않는다」와 어긋나지 않는다 | — |
| 12. 동의 방식 | 학습 점수와 순위는 별도의 동의 화면 없이 방침 고지로 알린다 | 2026-12-30 사용자 결정 (KAN-387, 방침 버전을 올리지 않는 결정과 같다, 5절 결정 기록) | `순위 화면에서 다른 이용자에게 보이는 값과 별명 규칙이 코드와 맞는다` |
| 13. 보호책임자 | 이성주, team2pl1@gmail.com | 2026-09-07 팀 결정 | `연락처가 있다 (Play·App Store 심사가 요구하는 항목)` |
| 14. 시행일 | 시행일 = 방침 버전 = `2026-10-04`. 머리와 14항 두 자리, `accentury-policy-version` 메타, backend `AccenturyProperties.Auth.PRIVACY_POLICY_VERSION`이 한 값 | KAN-269 (2026-10-04, 음성 저장 선택 동의 개정본). 그 앞 값은 KAN-240의 `2026-09-29`였다(2026-09-29 사용자 결정: 계정 절이 들어간 개정본에 새 버전을 붙이고 시행일도 같은 날로). 앱 두 곳의 상수(`LoginScreenState.kt`, `LoginScreenState.swift`)도 같은 값이다 | `게시 HTML의 방침 버전이 BE 설정 기본값과 같다`, `application.yml이 방침 버전을 덮어쓰지 않는다`, `시행일 표기 두 자리가 방침 버전과 같고…` |
| 전 절 | 법정 필수 절이 빠지지 않음 | 「개인정보 보호법」 제30조 + 실제 처리(국외 이전, 자동 수집 장치, 광고) | `법정 필수 절이 모두 있다` |
| 페이지 전체 | 외부 CSS·글꼴·스크립트 0 | KAN-133 AC "본문 교체는 S3 업로드 하나" | `외부 자원을 하나도 쓰지 않는다` |
| 페이지 전체 | noindex 없음, 자리표시자 문구 없음 | KAN-133 → KAN-176 인계 | `자리표시자를 막던 noindex가 없다`·`자리표시자 문구가 남아 있지 않다` |

## 2. 스토어 신고 대조표

Play 데이터 안전 답안의 정본은 `Accentury_App` 레포의 `docs/wiki/play-store-listing.md` §5, §6이다
(KAN-174, App PR #5로 2026-09-24 병합). 레포 분리(KAN-221) 뒤라 그 문서는 이 레포에서 고치지 않는다.
아래 「확정 답안」 열이 그 문서 §5, §6과 같은지는 App 레포에서 대조한다.
App Store 라벨(KAN-175)의 정본도 이제 `Accentury_App` 레포 `docs/wiki/app-store-listing.md` §6이다. 아래 App Store
표는 그 문서가 생기기 전의 2026-09-11 스냅샷이라, 어긋나면 §6이 이긴다.

답안은 2026-09-11 사업자 확정(Google AdMob)으로 굳었다. KAN-174 문서는 광고 도입 결정 이전에
쓰였으므로 지금 답과 확정 답안이 어긋나는 자리가 넷 있다.

| Play 데이터 안전 질문 | 지금 KAN-174 답 | 방침 본문의 대응 | 확정 답안 (2026-09-11) |
|---|---|---|---|
| 데이터를 수집·공유하나 | 예 | 1항 표 전체 | 그대로 예 |
| 제3자와 공유하나 | **아니요** ("광고 네트워크로 보내는 곳도 없다") | 2항 제3자 제공 표 — Google LLC (Google AdMob) 1행 | **예**. 제공 항목은 광고 식별자·IP·기기 정보·노출/클릭 기록, 받는 곳은 Google AdMob |
| 광고 ID 수집 | **수집하지 않음** (`google_analytics_adid_collection_enabled=false`) | 8항·10항 — 광고 SDK가 광고 식별자를 사용 | **수집함**. 목적은 「광고 또는 마케팅」. Analytics 쪽 false는 그대로 두고 AdMob SDK 몫을 따로 신고 |
| 광고 포함 (§6 콘텐츠 등급) | **아니요** | 10항 「서비스에는 광고가 표시됩니다」 | **예**. 콘텐츠 등급 설문도 다시 제출 |
| 음성 또는 사운드 녹음 | 수집됨, 「일시적으로만 처리되며 저장되지 않음」 | 1항 음성 행, 「음성 녹음」 산문, 「음성 저장과 AI 모델 학습 활용 (선택 동의)」 | **바뀜 (KAN-269, 2026-10-04)**. 선택 동의한 응시의 음성을 보관하므로 「일시적으로만 처리」 체크를 푼다. App Store 라벨의 오디오 데이터도 「수집」으로 바뀐다. 답안 정본은 `Accentury_App` 레포 `docs/wiki/play-store-listing.md` §5와 `docs/wiki/app-store-listing.md` §6이고, 콘솔 양식은 계정 소유자가 직접 고친다 |
| 앱 상호작용 | 수집됨, 목적 분석 | 1항 이용 통계 이벤트 행, 4항 | 변화 없음 |
| 비정상 종료 로그 | 수집됨, 목적 분석 | 1항 비정상 종료 로그 행, 4항 | 변화 없음 |
| 삭제 요청 방법 제공 | 아니요 | 6항 | **바뀜 (KAN-240)**. 앱 계정은 삭제(탈퇴)를 요청할 수 있다 (6항 임시 절차, 앱 안 탈퇴는 KAN-241). Play는 계정을 만드는 앱에 계정 삭제 방법을 요구한다 |
| 개인 정보(이메일, 이름, 생년월일, 성별) 수집 | 신고 없음 | 1항 「계정」, 3항 제공자 표 | **바뀜 (KAN-240)**. 앱 로그인(KAN-224) 출시 전에 Play 데이터 안전과 App Store 라벨에 계정 항목을 신고한다 |

App Store(KAN-175)도 같은 이유로 세 줄이 바뀐다. 이 표는 KAN-175 문서(`app-store-listing.md` §6)로 옮겨졌고, 계정 항목(KAN-240)의 신고는 그 문서에서 고친다.

| App Store 개인정보 라벨 | 지금 기준 | 확정 답안 (2026-09-11) |
|---|---|---|
| 「추적(Tracking)」 해당 여부 | 해당 없음 — IDFA 미수집, ATT 프롬프트 불필요 (`docs/wiki/analytics.md` §8) | **해당함**. ATT 프롬프트 필요, 「사용자를 추적하는 데 사용되는 데이터」에 식별자·사용 데이터 신고. ATT 거부 시 IDFA 미사용 |
| 식별자 › 기기 ID | 신고 없음 | **신고함** (AdMob SDK의 IDFA — 이용자가 ATT를 허용한 경우) |
| 사용 데이터 › 제품 상호작용 | 「사용자와 연결되지 않음」 | AdMob SDK 몫은 「추적에 사용됨」으로 별도 표기 |
| 진단 › 비정상 종료·성능 | 「사용자와 연결되지 않음」 | 변화 없음 |

## 3. prod 게시 게이트

prod 게시(`scripts/publish-privacy.sh prod`) 전에는 아래를 전부 닫는다.

| # | 자리 | 본문 행 | 닫는 조건 |
|---|---|---|---|
| 1 | 2항 제3자 제공 표 「광고 사업자 (확정 후 기재)」 | 294 | **완료 (2026-09-11, KAN-196 1단계)** — Google LLC (Google AdMob) |
| 2 | 4항 광고 국외 이전 「(확정 후 기재)」 | 361~363 | **완료 (2026-09-11)** — Google LLC 행에 합침 |
| 3 | 10항 「광고 사업자(확정 후 기재)」 | 499 | **완료 (2026-09-11)** |
| 4 | 10항 동의 설정 위치 「(도입 시 위치 확정)」 | 530 | **완료 (2026-09-11)** — 첫 실행 동의 시트 + 인트로 하단 링크로 확정 서술. UI 자체는 KAN-196 3단계가 만든다 |
| 5 | 10항 「4항과 이 항, 2항의 제3자 제공 표를 함께 채웁니다 (확정 후 기재)」 | 539~541 | **완료 (2026-09-11)** — 확정 문장으로 교체 |
| 6 | 시행일 「정식 게시일에 기재합니다」 | 머리, 14항 | **완료 (2026-09-29, KAN-240)** — 자리표시자는 남아 있지 않다. 시행일 = 방침 버전이다. prod 게시일이 이 날짜와 다르면 두 자리, 버전 메타, backend 상수, 앱 두 곳의 상수를 함께 게시일로 올린다 (4절 「방침 버전」) |
| 9 | 계정 PII 반영 (KAN-240) | 1, 3, 5, 6, 7, 11, 12, 14항 | **본문 반영 완료 (2026-09-29)**. 앱 로그인(KAN-224)을 prod에 내기 전에 이 본문이 prod에 게시돼 있어야 하고, 스토어 신고(2절의 KAN-240 두 행)도 그 전에 고친다 |
| 7 | 스토어 답안 일치 | — | 정본은 `Accentury_App` 레포 — App Store 라벨은 `docs/wiki/app-store-listing.md` §6 (KAN-175, 2026-09-23), Play 데이터 안전은 `docs/wiki/play-store-listing.md` §5·§6 (KAN-174). 둘이 2절 「확정 답안」대로 갱신됐는지 그 레포에서 확인한다 |
| 8 | 10항의 웹 광고 고지와 실제 배선 일치 | 10항 (배너 1개·웹 재응시 광고 없음) | **코드와 배포 배선은 끝났다** (2026-09-13, KAN-197 4단계) — 대기 화면 배너(`web/src/ads/AdSlot.tsx`), 빌드 변수와 `ads.txt` 생성 스텝(`.github/workflows/web-deploy.yml`), 태그 있는 빌드·없는 빌드 양쪽의 완주 E2E. 남은 것은 코드가 아니라 **운영 절차**다: AdSense 사이트 승인 → 광고 단위 생성 → `gh variable set` 두 개 → Release 배포. 그 넷이 끝나 `https://accentury.app/ads.txt`가 열리고 대기 화면에서 광고 요청이 나가야 고지가 사실이 된다. 그때까지는 방침이 앞서 있다 (`docs/wiki/ads-web-adsense.md` §10 체크리스트) |

1~5의 자리표시자는 확정 전에는 계약 테스트로 막지 않았다 — 막으면 확정 전 단계의 본문을 커밋할
수 없어 문서가 코드보다 뒤처지기 때문이다. 2026-09-11 확정 뒤로는 반대로 되살아나는 쪽을
막는다 (`「확정 후 기재」 자리표시자가 남아 있지 않다`, `privacy.test.mjs` 머리주석).

## 4. 변경 절차

코드에 적힌 사실이 바뀌면 순서는 이렇다.

1. **계약 테스트가 깨진다**: `node --test 'infra/privacy/*.test.mjs'`. 깨지지 않는 사실이면 2번부터 사람이 시작한다.
2. **본문을 고친다**: `infra/privacy/privacy.html`.
3. **이 문서의 매핑을 갱신한다**: 1절의 해당 행. 근거 경로와 행 번호까지.
4. **스토어 답안을 갱신한다**: `Accentury_App` 레포 `docs/wiki/play-store-listing.md` §5, §6 (KAN-174)과 `Accentury_App` 레포 `docs/wiki/app-store-listing.md` §6 (KAN-175). 신고와 실제 동작이 어긋나는 것이 정책 위반이다.
5. **게시한다**: `scripts/publish-privacy.sh --render prod`로 올라갈 본문을 확인하고 `scripts/publish-privacy.sh prod`로 올린다 (3절 게이트를 먼저 닫는다).

예를 들어 `infra/modules/fargate/variables.tf`의 `log_retention_days`를 14에서 30으로 올리면
본문에서 고칠 자리는 두 곳이다 — **1항 표의 「서버 운영 로그」 행**과 **5항 파기 목록의 로그 줄**.
계약 테스트는 로그 일수를 붙들지 않으므로 이때는 아무것도 깨지지 않는다. 이 표가 유일한 경보다.

반대로 음성 즉시 삭제·30분 청소·24시간 보존·서울 리전을 건드리면 테스트가 먼저 깨진다.
1항 표는 행 단위로 붙들려 있어(`1항 표의 보유 기간이 행마다 코드와 맞는다`), 보유 기간 칸의
수치나 기준점이 바뀌면 다른 절에 같은 낱말이 남아 있어도 그 행에서 걸린다.

### 방침 버전 (KAN-240)

가입 동의 버전은 네 곳이 한 값이어야 한다. 방침을 개정하면 넷을 함께 올린다.

| 자리 | 값의 쓰임 |
|---|---|
| `infra/privacy/privacy.html`의 `<meta name="accentury-policy-version">`와 시행일 두 자리 | 이용자가 읽는 문서의 버전 |
| backend `AccenturyProperties.Auth.PRIVACY_POLICY_VERSION` (`auth.privacyPolicyVersion`의 기본값) | 서버가 받는 유일한 동의 버전. 다르면 400 `AUTH_CONSENT_REQUIRED` |
| `Accentury_App` 레포 Android `app/src/main/java/com/accentury/app/auth/LoginScreenState.kt`의 `PRIVACY_POLICY_VERSION` | Android 앱이 가입 때 보내는 값 |
| `Accentury_App` 레포 iOS `ios/AccenturyCore/Sources/AccenturyCore/Auth/LoginScreenState.swift`의 `privacyPolicyVersion` | iOS 앱이 가입 때 보내는 값 |

앞의 둘은 `privacy.test.mjs`가 대조하고, 앱 두 곳은 레포가 달라 테스트로 묶지 못한다. 서버 배포와 앱 상수가
어긋나면 그동안 앱의 **새 가입**이 전부 400이다(재로그인은 동의 필드를 보지 않아 영향이 없다). 그래서 순서는
앱 상수를 먼저 올린 빌드를 준비하고, 서버와 방침 게시를 같은 날 한다. 개정 뒤 기존 계정의 재동의 흐름은
아직 없다 (명세서 §7 미결, KAN-240 범위 제외).

## 5. 결정 기록

| 날짜 | 결정 | 본문에 남은 자리 |
|---|---|---|
| 2026-12-30 | **학습 점수와 전국 순위를 고지하고 방침 버전은 올리지 않는다 (KAN-386, KAN-387, 사용자 결정).** 순위표의 이름은 서버가 지은 자동 별명만 쓰고 이용자가 직접 입력하지 않는다 - 부적절한 이름을 검수할 일이 없고, 이름과 로그인 닉네임이 순위표에 나가지 않는다. 별명은 하루 5번까지 다시 뽑을 수 있다. 순위표에서만 빠지는 선택 기능은 두지 않는다. 점수가 없는 계정은 순위표에 없다. 방침은 문안만 고치고 버전(`2026-10-20`)은 그대로이며 재동의를 받지 않는다 | 1항 표 「학습 점수와 순위 (앱)」 행과 같은 이름의 절, 계정 절, 2항 맺음 문단, 5항, 12항 |
| 2026-11-24 | **음성 저장 동의 버전만 `2026-11-24`로 올리고 기존 동의는 유효하게 둔다 (KAN-366, PR #83 리뷰 반영 2026-11-26 사용자 결정).** App Store 5.1.1(i)/5.1.2(i) 거절(빌드 17) 대응으로 동의 문구에 수신처(Accentury가 직접 운영하는 서버, 외부 AI 회사 미전송)를 넣었다. 방침 본문과 방침 버전(`2026-10-20`)은 그대로다. 옛 빌드(Android 현행, iOS 17)의 계정 동의는 앱이 서버 `currentVersion`을 실어 보내 옛 문안을 보고 동의해도 `2026-11-24`로 기록되는데, 이를 받아들인다 - 차이는 고지 문장 추가뿐이고 빌드 18 보급 전까지의 한시적 상태다. 옛 문안(`2026-10-04`)으로 이미 동의한 계정과 세션은 재동의 없이 유효하다. 방침 본문이 이미 「서비스 서버와 분석 서버(모두 저희가 운영합니다)」, 「동의 여부와 관계없이 음성을 제3자에게 전송하지 않습니다」를 고지해 동의 범위가 바뀌지 않았다 | 없음(본문 무변경) |
| 2026-11-10 | **탈퇴 문구를 앱 안 경로로 고치고 번역 신고를 받는다 (KAN-343).** 자체 App Store 가이드라인 감사의 서버 몫이다. 6항이 앱 안 탈퇴를 「준비 중」으로 적고 있던 것을 실제 경로로 고쳤다. 탈퇴 때 카카오는 Admin 키로, 네이버는 앱이 보낸 토큰으로 연결 해제를 요청한다(실패해도 탈퇴는 성공). 부적절한 번역 결과의 신고를 DB에 1년 보관하고 개발팀 슬랙(후기와 같은 채널)으로 알린다. 탈퇴와 게스트 계정 파기는 신고의 계정 연결만 끊는다. **탈퇴 시 선택 동의 음성과 연결 기록을 지우는 안은 채택하지 않았다** - 지금처럼 탈퇴 뒤에도 남긴다(KAN-269 결정 유지). 방침 버전은 올리지 않는다(문안만 수정) | 1항 표 「번역 신고 기록 (앱)」 행과 「사투리 번역기 (앱)」 절, 4항 Slack `<dl>`, 5항, 6항 |
| 2026-11-10 | **게스트 계정을 둔다 (KAN-329).** App Store 심사(1.0 빌드 15, 2026-11-09 거절)가 지침 5.1.1(v)로 계정 기반이 아닌 기능을 회원가입 없이 쓸 수 있어야 한다고 지적했다. 앱의 「로그인 없이 둘러보기」가 서버에 게스트 계정을 만들고, 게스트는 사투리 번역기만 쓴다(억양 학습과 단어 학습은 로그인 계정 전용으로 둔다). 동의는 발급 때 받는다. 게스트에게는 앱 안 탈퇴가 없고 Refresh가 만료되면 되찾을 길이 없으므로, 30일 동안 이용하지 않은 게스트 계정을 자동 파기한다. 같은 IP의 발급은 하루 단위로 묶고 IP는 해시로만 둔다. 방침 버전은 올리지 않는다(문안만 수정) | 머리말, 1항 표 「게스트 계정 (앱)」과 「게스트 계정 발급 횟수 (앱)」 행, 새 절 「게스트 계정 (앱)」, 「사투리 번역기 (앱)」 절, 5, 6, 7, 12항 |
| 2026-11-10 | **로그인 제공자가 준 성별을 저장하지 않는다 (KAN-328, PR #68 리뷰 반영).** 같은 날 앞 결정은 가입과 프로필 완료 전 로그인에서 카카오, 네이버의 성별을 채웠는데, 그러면 이용자가 고르기 전에 성별이 저장된다는 리뷰 지적을 받아들였다. `IdpProfile`에서 성별 자리를 빼 검증기가 성별을 읽지 않고, 성별은 추가 정보 화면에서 고를 때만 저장한다. 재로그인도 성별을 건드리지 않는다. 수집이 더 줄어드는 변경이라 방침 버전은 그대로다(문안만 수정) | 「계정」 절의 테스트 시작 조건 문단, 3항 제공자 표의 카카오와 네이버 행과 표 아래 문단 |
| 2026-11-10 | **성별을 선택 항목으로 바꾼다 (KAN-328).** App Store 심사(1.0 빌드 15, 2026-11-09 거절)가 지침 5.1.1(v)로 앱의 핵심 기능과 무관한 성별을 필수로 받는다고 지적했다. 프로필 완료 판정에서 성별을 빼고, 추가 정보 저장이 성별 없는 요청을 받는다. 로그인 제공자(카카오, 네이버)가 준 성별은 가입과 프로필 완료 전 로그인에서 지금처럼 채우되, 프로필이 완료된 뒤에는 비어 있어도 다시 채우지 않는다 - 이용자가 고르지 않기로 한 값이 재로그인으로 되돌아가지 않게 한다(같은 날 위 결정으로 바뀌어 제공자 성별은 저장하지 않는다). 수집이 줄어드는 변경이라 방침 버전은 올리지 않는다(문안만 수정) | 1항 표 「계정 (앱)」 행, 「계정」 절의 성별 항목과 테스트 시작 조건 문단 |
| 2026-11-07 | **번역 서버 요청 횟수를 계정에 하루 동안 둔다 (KAN-322).** 번역이 된 경우만 세면 거절되는 문장의 반복이 걸리지 않아 그날 번역 서버에 보낸 요청 횟수를 같은 저장소에 두고 같은 시각에 지운다. 항목이 하나 늘었지만 이용 횟수와 같은 종류이고 목적, 장소, 기간이 같아 방침 버전은 올리지 않는다(문안만 수정) | 1항 표 「번역 이용 횟수 (앱)」, 「사투리 번역기 (앱)」 절 |
| 2026-11-04 | **사투리 번역기를 양방향으로 넓힌다 (KAN-316).** 사투리 → 표준어 번역이 생겨 1항 번역기 절을 양방향 문구로 고치고, 기록 항목에 요청의 번역 방향을 더했다. 2항과 4항의 이용 목적은 「번역 결과(사투리 또는 표준어) 생성」으로 넓혔다. 번역 방향은 이용자 식별과 무관한 요청 속성이고 전송 상대, 보관 장소, 기간이 같아 방침 버전은 올리지 않는다(문안만 수정) | 1항 표 「번역 기록 (앱)」 행과 「사투리 번역기 (앱)」 절, 2항 Gemini 행, 4항 Gemini `<dl>` |
| 2026-10-14 | **출석일을 계정에 남긴다 (KAN-286).** 홈의 연속 출석을 위해 레벨테스트 완주, 단어 세트 완료, 억양 채점 완료가 있었던 날짜(KST)만 하루 1건 남긴다. 앱 열기는 출석이 아니다. 기존 학습 기록 절은 시도 기록만 적고 있어 출석일을 덮지 않으므로 새 절을 둔다. 방침 버전은 `2026-10-15`로 올린다(2026-10-15 사용자 결정, backend 상수와 앱 두 상수(Android, iOS)를 함께) | 1항 표 「출석 기록 (앱)」 행, 새 절 「출석 기록 (앱)」, 계정 절, 5항 |
| 2026-10-11 | **학습 기록 보관 기간은 탈퇴까지이고 레벨테스트 최근 등급을 계정에 남긴다 (KAN-268).** 단어 학습 기록을 처음 고지하고, 홈의 테스트 전후 판정과 추천을 위해 최근 등급 1건을 계정에 둔다(점수 없음). 진도는 따로 저장하지 않는다. 방침 버전은 올리지 않는다(문안만 수정, 재동의 불필요) | 1항 표 「단어 학습 기록 (앱)」과 「레벨테스트 최근 등급 (앱)」 행, 새 절 「단어 학습 (앱)」과 「레벨테스트 최근 등급 (앱)」, 「억양 학습 (앱)」, 「테스트 세션」, 계정 절, 5항 |
| 2026-10-10 | **억양 학습 채점을 방침에 넣는다 (KAN-267).** 학습 시도 기록은 계정에 탈퇴까지 남기고, 학습 녹음은 레벨테스트 음성과 같은 선택 동의를 따른다(동의한 계정만 음성 버킷 학습 트리에 보관, 미동의는 아무것도 남기지 않음). 방침 버전은 올리지 않는다(문안만 수정). 단어 학습 기록(KAN-265)의 고지는 아직 없다 - 학습 기록 고지는 KAN-268 몫으로 남아 있다 | 1항 표 「억양 학습 기록 (앱)」 행과 「음성 저장과 학습 활용」 행, 「음성 저장과 AI 모델 학습 활용 (선택 동의)」 절, 새 절 「억양 학습 (앱)」, 계정 절, 5항 |
| 2026-10-08 | **사투리 번역기를 방침에 넣는다 (KAN-266).** 입력 문장이 Gemini API 무료 등급으로 가고 구글이 제품 개선에 쓸 수 있으며 사람이 검토할 수 있다는 조건을 수용하고, 그 대신 고지를 갱신했다. prod는 번역 기록을 만료 없이 보관하되 계정 ID 대신 대체 ID만 적고 탈퇴하면 대응표 행을 지운다. 별도 동의 없이 방침 고지로 갈음하고 방침 버전은 올리지 않는다(문안만 수정). staging은 기록하지 않지만 방침 문서는 두 환경이 같은 문구를 쓴다 | 1항 표 「번역 기록 (앱)」 행과 새 절 「사투리 번역기 (앱)」, 2항 표, 3항 AWS 행, 4항 Gemini `<dl>`, 5, 6, 12항 |
| 2026-10-01 | **스토어 답안의 정본을 `Accentury_App` 레포 문서로 넘긴다 (KAN-175 심사 제출 준비).** 시행일은 KAN-240이 2026-09-29로 이미 기재했고 계약 테스트가 방침 버전·backend 상수와 함께 묶어 두어, 날짜를 다시 올리는 것은 prod 게시일에 네 자리와 앱 두 상수를 같이 올릴 때의 일이다. 이 회차는 문서 포인터만 고쳤다 | 3절 게이트 6·7행, 4절 4단계, 2절 머리 (본문 무변경) |
| 2026-09-01 | 사용자 음성을 S3에 저장하지 않는다 | 1항 「음성은 데이터베이스나 S3 같은 영속 저장소에 저장하지 않습니다」 |
| 2026-09-28 | **staging 게시본에만 학습 수집 예외를 적는다 (KAN-239).** staging 학습 버킷(KAN-201)이 고지와 달리 누구의 음성이든 모으고 있어, 수집 대상을 동의한 테스터 계정으로 한정하고 세션을 가명화한 뒤 그 사실을 staging 본문에 적었다. prod 게시본은 무변경이고(위 행의 문구 그대로) 파일은 하나로 두되 `staging-only` 주석 블록을 게시 스크립트가 prod에서 잘라낸다. 그 전까지 쌓인 382개 객체는 동의 여부를 확인할 수 없어 전량 파기했다 | 1항 음성 산문 뒤 staging-only 블록 |
| 2026-10-04 | **KAN-239의 수집 한정을 되돌린다.** 사용자 결정으로 동의 테스터 한정, 세션과 작업 ID 가명화, 수명주기 만료일, 버킷 정책과 학습 읽기 역할, 스위치 이름(`consented-bucket`)을 KAN-201 상태로 되돌렸다. staging은 익명 웹 세션을 포함한 모든 음성을 다시 저장한다. staging 본문의 학습 수집 고지는 고치지 않기로 해 본문(동의한 테스터만, 가명, 보유 기간)과 구현이 어긋난 채다 | 1항 음성 산문 뒤 staging-only 블록 (무변경) |
| 2026-10-04 | **음성 저장을 두 환경 공통의 선택 동의로 바꾼다 (KAN-269).** 위 행의 「본문과 구현이 어긋난 채」를 이 결정이 닫는다. 음성은 공유 음성 전용 버킷 `accentury-voice-<account>`에 접두사 `staging/`과 `prod/`로 나눠 저장한다. 저장 대상은 음성 저장과 AI 모델 학습 활용에 선택 동의한 응시뿐이고(웹과 앱 모두), 이 동의는 필수 방침 동의와 별개다. 세션 ID와 작업 ID는 가명화하지 않고 그대로 둔다. 앱 계정은 계정 ID와 음성 세션 ID를 잇는 연결 표를 두어 세션 만료와 탈퇴 뒤에도 남긴다. **prod도 이제 음성을 저장한다** - 2026-09-01 결정(「사용자 음성을 S3에 저장하지 않는다」)은 선택 동의를 하지 않은 응시에만 남는다. 방침 버전을 `2026-10-04`로 올렸다. staging 전용 고지 블록은 비웠고 자르는 경로는 남겼다 | 1항 표 「음성 녹음」, 「음성 저장과 학습 활용 (선택 동의)」, 「테스트 세션」 행과 「음성 녹음」 산문, 새 절 「음성 저장과 AI 모델 학습 활용 (선택 동의)」, 「계정」 절, 3항 AWS 행과 산문, 5, 6, 7, 11, 12, 14항, 머리말 |
| 2026-09-29 | **앱 계정 PII를 방침에 반영한다 (KAN-240).** 방침 버전을 `2026-09-29`로 올리고 시행일도 같은 날로 적었다. 서버는 가입 동의를 이 버전과 정확 일치로만 받는다(형식 정규식 검사를 대체). 탈퇴 API(KAN-241) 전의 임시 탈퇴 절차는 보호책임자 이메일 요청이다. 성별, 이름, 이메일의 처리 목적은 회원 관리와 응시자 통계로 적었다(코드에는 아직 활용처가 없다). IdP 표는 티켓대로 3항에 뒀다. 세션 생성 로그에서 `userId`를 뺐다 | 1항 표 「계정 (앱)」, 「로그인 토큰」 행과 「계정」 절, 3항 제공자 표, 5, 6, 7, 11, 12, 14항 |
| 2026-09-01 | 방침 URL은 `/privacy.html` (확장자 없는 경로는 SPA 재작성에 먹힌다) | 14항 URL, `infra/privacy/README.md` |
| 2026-09-07 | 개인정보 보호책임자 이성주, 문의처 team2pl1@gmail.com | 13항 |
| 2026-09-07 | 시행일은 초안 날짜가 아니라 정식 게시일에 기재한다 | 102·571행 (prod 게이트) |
| 2026-09-07 | **1차 배포에 맞춤형 광고를 넣는다 (앱과 웹 모두).** 사업자 미정 | 1항 광고 행, 2항 제3자 제공 표, 4항, 8항, 10항 전체, 12항 |
| 2026-09-07 | PR #89 리뷰: 분기 뒤 Dev에 들어온 **KAN-164(카카오 공유 웹훅 수신)**를 본문에 반영한다 — 저장하는 것은 전송 완료 수와 중복 판별용 식별값(7일)뿐 | 1항 표 「익명 통계」·「공유 전송 알림 기록」 행과 산문, 5항 파기 목록, 9항 |
| 2026-09-07 | 위 결정으로 KAN-2의 「동의 화면 범위 제외」가 부분 번복됐다 — 개인정보 수집·이용 동의 화면은 여전히 두지 않지만, **맞춤형 광고 동의 UI는 별도로 둔다** | 12항 「다만 맞춤형 광고는 별도로 동의를 받습니다」 |
| 2026-09-11 | **광고 사업자는 Google LLC의 Google AdMob** (Firebase 프로젝트 공유, KAN-196 팀장 결정). 광고 자리는 분석 대기 화면 전면 광고와 결과 화면 「다시 테스트하기」 보상형 광고 둘. 동의는 인트로 첫 실행 동의 시트, 철회는 인트로 하단 방침 링크(KAN-177) 옆 링크. 거부 시 비맞춤 광고(npa)만, iOS ATT 거부 시 IDFA 미사용. 아동 대상 아님 유지 | 1항 광고 행, 2항 제3자 제공 표, 4항 Google LLC `<dl>`, 10항 도입·거부와 철회·보유 기간과 국외 이전 |
| 2026-09-13 | **브라우저 단독 실행의 광고 사업자는 Google LLC의 Google AdSense** (KAN-197 팀장 결정 — AdMob은 웹을 지원하지 않는다). 자리는 분석 대기 화면 배너 1개이고 웹의 재응시에는 광고가 없다. 동의는 웹이 묻고 브라우저 저장소에 두며, 앱 WebView 안에서는 이 웹 광고 태그를 설치하지 않는다 (정책). 정본은 `docs/wiki/ads-web-adsense.md` | 2·4·8·10항 |
| 2026-09-15 | **결과 화면에서 이용 후기를 받는다 (KAN-211).** 별점(선택)·본문(1~500자, 필수)·회신 이메일(선택)을 세션당 1건, **1년** 보관하고 저장 시점 등급·테스트/점수 버전·플랫폼·트래픽을 함께 복사한다(세션과 FK 없음). 저장이 커밋되면 슬랙 `#feedback`으로 알림이 나가되 **이메일은 싣지 않는다**. 계측은 `feedback_opened`·`feedback_submitted(rating)` 둘뿐. **회신 이메일이 이 서비스가 받는 유일한 개인 식별 정보라**, 6항의 「개인을 알아볼 수 있는 값이 없다」 전제에 예외를 더하고 그 주소로 삭제·열람을 요청할 경로를 적었다. Slack은 3항 위탁이 아니라 **4항 국외 이전**으로 분류했다(위 4항 행의 근거). 정본은 [`feedback.md`](feedback.md) | 1항 표와 그 아래 「이용 후기」 절, 4항 Slack `<dl>`, 5항 파기 목록, 6항 권리 마지막 문단, 11항 목록, 12항 |
| 2026-09-11 | KAN-196 리뷰 반영. (P1-4) 비맞춤 광고 문장에서 「광고 식별자 대신」을 뺐다 — npa는 식별자를 빈도 제한·집계·부정 방지에 계속 쓴다(위 10항 근거 행). (P2-1) 10항 「앱과 웹에」 → 「앱에」 — 웹 광고는 KAN-197에서 사업자·형식이 정해지면 그때 적는다. 2026-09-07 「앱과 웹 모두」 결정 자체는 유효하고 웹 몫의 고지만 미룬 것이다 | 10항 도입 문장, 10항 「동의」 문단, `privacy.test.mjs` 「광고 식별자 대신」 가드 |

## 6. 팀 확인이 필요한 것

- **Crashlytics 90일, GA4 2개월** — 둘 다 콘솔 기본값으로 적었고 레포에는 근거가 없다. 콘솔에서 실제 설정을 확인해 다르면 1항 표와 4항을 고친다.
- **운영 주체 표기** — 지금은 「Accentury 팀(이박이일)」이다. 사업자 등록이 없어 상호·대표자·주소를 적지 않았다. 광고 수익이 생기면 사업자 표기가 필요한지 확인해야 한다.
- **선택 동의 음성의 보유 기간 문구** (KAN-269) - 본문은 「학습 목적 달성 시까지」로 적었고 자동 만료가 없다. 이 문구는 잠정이고 개인정보 보호책임자의 검토를 기다린다. 검토 결과에 따라 1항 표, 선택 동의 절, 5항 파기 목록, 계약 테스트의 해당 문자열을 함께 고친다.
- **웹의 만 14세 미만** (KAN-269) - 웹에는 계정과 생년월일 확인이 없어, 음성 저장 선택 동의의 문안이 만 14세 이상 확인을 겸한다(7항). 본인 확인 수단이 따로 없다는 한계는 그대로다.
- **방침 버전 날짜와 실제 prod 게시일** (KAN-269, KAN-286) - 버전과 시행일을 `2026-10-20`으로 적었다(KAN-286, 처음 `2026-10-15`로 적었다가 prod 게시일에 맞춰 올림, 그 앞은 `2026-10-04`). prod 게시일이 이 날짜와 다르면 게시일로 다시 맞춘다(4절 「방침 버전」의 네 자리와 앱 두 상수).
- **앱 상수와 서버 배포의 순서** (KAN-269) - 서버는 가입 동의의 방침 버전이 게시 버전과 정확히 같지 않으면 가입을 거절한다. 지금 버전(`2026-10-20`) 상수를 담은 앱이 서버 배포보다 먼저이거나 함께 나가야 한다. 어긋난 동안에는 앱의 새 가입이 막힌다.
- **연령 기준 세 가지의 관계** - Play 타겟층은 18세 이상만 신고했고(`Accentury_App` 레포 `docs/wiki/play-store-listing.md` §6, 「누구를 겨냥했나」이지 연령 제한이 아니다), 가입은 만 14세 이상만 받는다(7항, `ProfileRules.MINIMUM_AGE`). App Store 등급은 `app-store-listing.md`에서 정한다. 셋이 서로 모순은 아니지만, 14~17세 가입을 받는 것이 Play 18세 이상 신고와 함께 문제 되지 않는지 스토어 신고를 고칠 때 확인한다.
- **만 14세 미만이 추가 정보 단계에서 거절될 때 이미 만들어진 계정 행** - IdP가 생년월일을 주지 않은 경우(구글, 애플) 계정 행은 로그인 때 만들어지고, 생년월일은 추가 정보 화면에서 거절된다. 이때 생년월일은 저장하지 않지만 IdP가 준 이메일과 이름은 계정 행에 남는다. 7항은 「그 생년월일은 저장하지 않는다」까지만 약속한다. 거절된 계정 행을 지울지는 탈퇴(KAN-241)와 함께 정한다.
- **이메일로 본인 확인이 안 되는 계정의 탈퇴 요청** (KAN-240 Codex 리뷰 P2) - 애플 전달용 주소 사용자와 이메일 등록 전에 멈춘 계정은 6항의 「계정 이메일로 요청」을 따를 수 없어, 방침은 「확인 방법을 따로 안내」까지만 약속한다. 앱 안 탈퇴(KAN-241)가 나오면 사라지는 문제지만, 그 전에 요청이 오면 무엇으로 본인임을 확인할지 개인정보 담당이 정한다.
- **성별과 이름의 활용처** - 방침은 목적을 「응시자 구성 파악과 서비스 개선」, 「회원 식별과 문의 응대」로 적었지만 코드에 아직 쓰는 곳이 없다. 성별은 선택 항목으로 바꾸고 로그인 제공자가 준 값도 저장하지 않게 됐다(KAN-328). 다만 카카오와 네이버 개발자 콘솔의 동의 항목에 성별이 남아 있으면 이용자에게 쓰지 않는 정보의 제공 동의를 받는 셈이라, 콘솔에서 성별 동의 항목을 뺄지 개인정보 담당이 확인한다.
- **광고 사업자** — 2026-09-11 앱은 Google AdMob, 2026-09-13 브라우저 웹은 Google AdSense로 확정돼 3절의 자리표시자 1~5를 닫았다. 남은 게이트는 시행일(6), 스토어 답안 일치(7), 웹 광고 배선 일치(8)다.
- **Slack을 국외 이전으로 분류한 것이 맞는지 최종 확인** (KAN-211) — 후기 본문에 개인정보가 섞일 **가능성**을 근거로 4항에 적었다. 위탁(3항)으로 보는 해석도 성립하고, 그 경우 4항 `<dl>`을 3항 표의 한 행으로 옮긴다. 둘 다 적는 길(Firebase처럼)도 있다. 고지가 빠지는 쪽이 아니라 **어느 절에 적는가**의 문제라 게시 전까지 바꿀 수 있다.
- **prod 게시 전 시행일** (KAN-211과 무관하게 열려 있는 3절 게이트 6번) — 본문 머리와 14항 두 자리를 게시 당일 날짜로 바꾼다. 이 티켓이 본문을 늘렸어도 그 게이트는 그대로다.
- **후기 삭제 요청의 처리 주체** — 6항이 약속한 「지체 없이 삭제」는 지금 운영자 수작업이다(DB 직접 조회). 요청이 실제로 오기 시작하면 누가 받고 얼마 안에 처리하는지를 정해야 한다.
- **웹 광고와 스토어 신고의 관계** — 2절의 확정 답안은 앱(AdMob) 기준이다. AdSense는 웹 전용이라 Play·App Store 신고가 달라지지 않지만, 스토어 문서를 갱신할 때 「광고 ID 수집」 답이 앱 몫이라는 것을 흐리지 않게 적는다.
- **순위 화면의 공개를 어느 절에 적는가** (KAN-387) - 별명과 학습 점수와 순위가 다른 이용자에게 보이는 것을 2항 제공 표의 행이 아니라 2항 맺음 문단과 1항의 절에 적었다. 제3자 제공으로 보아 표에 넣어야 하는지는 개인정보 담당이 확인한다. 스토어 신고(Play 데이터 안전, App Store 라벨)에 학습 점수와 별명이 영향을 주는지도 `Accentury_App` 레포의 `play-store-listing.md` §5와 `app-store-listing.md` §6에서 대조한다.
