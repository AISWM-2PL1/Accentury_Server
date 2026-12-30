package app.accentury.backend.common;

import org.springframework.http.HttpStatus;

/**
 * API 오류 코드 정의서.
 * <p>
 * App-Backend API 명세서 §2.4 - 도메인별 네임스페이스로 나뉜다:
 * SESSION_* / ITEM_* / AUDIO_* / ANALYSIS_* / RESULT_* / RATE_* + 공통.
 * 클라이언트가 닿지 않는 운영자 전용 API(§6)의 ADMIN_*(KAN-106)는 §2.4 밖의 별도 묶음이다.
 * <p>
 * 각 코드는 자기의 HTTP 상태와 재시도 가능 여부, 기본 메시지를 스스로 알고 있어서,
 * 던지는 쪽은 {@code throw new ApiException(ErrorCode.SESSION_EXPIRED)} 한 줄이면 된다.
 * 지금은 각 네임스페이스의 대표 코드만 있고, API를 개발하면서 필요한 코드를 추가한다.
 */
public enum ErrorCode {

    // === SESSION_* : 익명 세션 (KAN-9) ===
    SESSION_EXPIRED(HttpStatus.UNAUTHORIZED, false, "세션이 만료되었습니다. 테스트를 다시 시작해 주세요."),
    SESSION_FORBIDDEN(HttpStatus.FORBIDDEN, false, "이 세션에 접근할 수 없습니다."),
    SESSION_COMPLETED(HttpStatus.CONFLICT, false, "이미 완료된 테스트입니다."),

    // === ITEM_* : 문항 (KAN-10, 13, 15) ===
    ITEM_NOT_IN_VERSION(HttpStatus.UNPROCESSABLE_CONTENT, false, "이 테스트 버전에 없는 문항입니다."),
    ITEM_WRONG_TYPE(HttpStatus.CONFLICT, false, "문항 유형이 올바르지 않습니다."),
    // 새 키의 재제출 거절 (KAN-15) - 확정 플로우(§5.7)에 답 변경이 없어 클라이언트 오류로 본다.
    ITEM_ALREADY_ANSWERED(HttpStatus.CONFLICT, false, "이미 답변한 문항입니다."),

    // === AUDIO_* : 음성 업로드 (KAN-23) ===
    AUDIO_FORMAT_UNSUPPORTED(HttpStatus.UNSUPPORTED_MEDIA_TYPE, false, "지원하지 않는 오디오 형식입니다. (WAV 16kHz mono)"),
    AUDIO_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, false, "녹음 파일이 너무 큽니다. (최대 1MB)"),
    AUDIO_TOO_LONG(HttpStatus.UNPROCESSABLE_CONTENT, false, "녹음이 너무 깁니다. (최대 10초)"),
    AUDIO_TOO_QUIET(HttpStatus.UNPROCESSABLE_CONTENT, true, "녹음이 너무 조용합니다. 다시 시도해 주세요."),

    // === ANALYSIS_* : AI 분석 (KAN-22, 24) ===
    ANALYSIS_TIMEOUT(HttpStatus.SERVICE_UNAVAILABLE, true, "분석이 지연되고 있습니다. 잠시 후 다시 시도해 주세요."),
    ANALYSIS_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, true, "분석 서버에 연결할 수 없습니다."),
    ANALYSIS_MISREAD(HttpStatus.UNPROCESSABLE_CONTENT, true, "제시된 문장과 다른 내용이 녹음되었습니다."),
    // AI가 끝까지 분석했지만 결과 값에 NaN이나 무한대가 섞여 점수를 낼 수 없는 경우다 (KAN-272).
    // 같은 음성은 다시 분석해도 결과가 같아 AI에 재전송하지 않고, 사용자에게 재녹음을 연다.
    ANALYSIS_UNSCORABLE(HttpStatus.UNPROCESSABLE_CONTENT, true, "음성을 분석하지 못했습니다. 다시 녹음해 주세요."),

    // === RESULT_* : 결과 (KAN-25) ===
    RESULT_NOT_READY(HttpStatus.CONFLICT, true, "결과를 준비하고 있습니다."),
    RESULT_INCOMPLETE(HttpStatus.UNPROCESSABLE_CONTENT, false, "아직 완료하지 않은 문항이 있습니다."),
    RESULT_RETAKE_REQUIRED(HttpStatus.CONFLICT, true, "실패한 문항이 있습니다. 다시 녹음해 주세요."),
    RESULT_EXPIRED(HttpStatus.GONE, false, "결과 보관 기간(24시간)이 지났습니다. 다시 테스트해 주세요."),

    // === FEEDBACK_* : 이용 후기 (KAN-211) ===
    // 세션당 후기는 하나다 (2026-09-15 결정) - 같은 키의 재전송은 200이고, 새 키의 재제출이
    // 여기로 온다. 시간이 지나도 풀리지 않는 상태이므로 retryable=false다 - 클라이언트가
    // 다시 시도해서 될 일이 아니라 "이미 보냈다"를 보여 줘야 한다.
    FEEDBACK_ALREADY_SUBMITTED(HttpStatus.CONFLICT, false, "이미 후기를 보냈습니다."),

    // === RATE_* : 요청 제한 (KAN-23, KAN-28) ===
    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, true, "요청이 너무 많습니다. 잠시 후 다시 시도해 주세요."),
    // 시간이 지나도 풀리지 않는 상한이므로 retryable=false - RATE_LIMITED와 다르다.
    RATE_RETAKE_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, false, "이 문항의 업로드 횟수 상한을 넘었습니다. (최대 5회)"),

    // === ADMIN_* : 운영자 전용 API (§6, KAN-106, KAN-26) ===
    // 클라이언트가 닿지 않는 경로라 §2.4의 클라이언트 네임스페이스와 섞지 않는다.
    // 토큰 누락과 불일치를 구분하지 않는다 - 세션 토큰(SESSION_EXPIRED)과 같은 이유다.
    ADMIN_UNAUTHORIZED(HttpStatus.UNAUTHORIZED, false, "관리자 API 인증에 실패했습니다."),
    // 최초 발행 직후처럼 직전 활성 버전이 없는 상태의 롤백 요청 (KAN-26). 시간이 지난다고
    // 풀리지 않으므로 retryable=false다 - 되돌리려면 버전을 명시한 활성 전환을 써야 한다.
    ADMIN_ROLLBACK_UNAVAILABLE(HttpStatus.CONFLICT, false, "되돌아갈 이전 활성 버전이 없습니다."),
    // MVP에서 활성화할 수 없는 방언의 정의 (§6 - 경북 정의는 활성화 불가, KAN-26).
    // 발행 검증이 경북 정의를 애초에 싣지 않으므로 지금은 도달하지 않는 방어선이다.
    ADMIN_DIALECT_NOT_ALLOWED(HttpStatus.CONFLICT, false, "MVP에서 활성화할 수 없는 방언의 정의입니다."),

    // === AUTH_* : 앱 계정 인증 (§2.1, §2.4, §3.9~§3.13, KAN-223) ===
    // Access 토큰의 부재, 서명 불일치, 만료, 모르는 사용자를 구분하지 않는다 - 세션 토큰(SESSION_EXPIRED)과
    // 같은 이유다. 클라이언트는 이 401이면 refresh 한 번 뒤 원래 요청을 다시 보낸다.
    AUTH_TOKEN_INVALID(HttpStatus.UNAUTHORIZED, false, "로그인이 필요합니다."),
    AUTH_IDP_TOKEN_INVALID(HttpStatus.UNAUTHORIZED, false, "로그인 정보를 확인할 수 없습니다. 다시 시도해 주세요."),
    // IdP 서버가 5xx를 주거나 응답하지 않을 때 - 우리 쪽이 아니라 상류 장애라 502다.
    AUTH_IDP_UNAVAILABLE(HttpStatus.BAD_GATEWAY, true, "로그인 서비스에 연결할 수 없습니다. 잠시 뒤 다시 시도해 주세요."),
    AUTH_CONSENT_REQUIRED(HttpStatus.BAD_REQUEST, false, "개인정보 수집 이용에 동의해야 가입할 수 있습니다."),
    // 만 14세 미만은 법정대리인 동의가 필요하다 (개인정보보호법 제22조의2) - 그 절차가 없으므로 가입을 막는다.
    AUTH_UNDER_AGE(HttpStatus.BAD_REQUEST, false, "만 14세 이상만 가입할 수 있습니다."),
    AUTH_REFRESH_INVALID(HttpStatus.UNAUTHORIZED, false, "로그인이 만료되었습니다. 다시 로그인해 주세요."),
    // 이미 회전된 Refresh의 재사용 - 복사본이 있다는 뜻이라 그 로그인의 토큰 패밀리 전체를 폐기한다.
    AUTH_REFRESH_REUSED(HttpStatus.UNAUTHORIZED, false, "로그인이 만료되었습니다. 다시 로그인해 주세요."),
    AUTH_PROFILE_INCOMPLETE(HttpStatus.FORBIDDEN, false, "추가 정보를 입력해야 테스트를 시작할 수 있습니다."),
    // 게스트 계정(§3.21, KAN-329)은 사투리 번역기만 쓴다 - 그 밖의 계정 API는 로그인 계정 전용이다. 프로필 미완료와
    // 코드를 가르는 것은 클라이언트가 갈 화면이 달라서다: 추가 정보 화면이 아니라 로그인 화면이다.
    AUTH_GUEST_NOT_ALLOWED(HttpStatus.FORBIDDEN, false, "로그인이 필요한 기능입니다."),
    // 같은 IP의 하루 게스트 발급 상한 (§2.5, §3.21). 다음 날에야 풀리므로 번역 일일 한도처럼 retryable=false다.
    AUTH_GUEST_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, false,
            "오늘은 로그인 없이 시작할 수 있는 횟수를 다 썼습니다. 로그인해 이용해 주세요."),
    // Refresh 저장소(DB의 refresh_token, guest_issue_quota 표) 호출 실패 - 로그인, 게스트 발급, refresh, 로그아웃이 해당한다.
    // 앱은 refresh가 401일 때만 로그아웃하므로 503은 로그인을 지우지 않는다 (KAN-382).
    AUTH_STORE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, true, "잠시 뒤 다시 시도해 주세요."),

    // === LEARNING_* : 단어 학습 (§2.4, §3.16, KAN-265)과 억양 학습 (§3.17 KAN-264, §3.19 KAN-267) ===
    // 세트와 시도는 계정 Access 토큰 뒤의 자원이다. 없는 세트와 없는 시도는 404이고, 남의 시도는 403이다
    // (FR-AC-11 - 세션 불일치의 403과 같은 규칙). 완료된 시도의 제출은 409, 답안이 빠진 완료는 422다.
    // 없는 억양 코스와 없는 대사 카드도 404다. 억양 학습 채점의 시도도 같은 시도 코드(404, 403)를 쓴다.
    LEARNING_SET_NOT_FOUND(HttpStatus.NOT_FOUND, false, "없는 어휘 세트입니다."),
    LEARNING_ATTEMPT_NOT_FOUND(HttpStatus.NOT_FOUND, false, "없는 학습 시도입니다."),
    LEARNING_ATTEMPT_FORBIDDEN(HttpStatus.FORBIDDEN, false, "이 학습 시도에 접근할 수 없습니다."),
    LEARNING_ATTEMPT_COMPLETED(HttpStatus.CONFLICT, false, "이미 완료한 세트입니다."),
    LEARNING_ATTEMPT_INCOMPLETE(HttpStatus.UNPROCESSABLE_CONTENT, false, "아직 답하지 않은 문항이 있습니다."),
    LEARNING_COURSE_NOT_FOUND(HttpStatus.NOT_FOUND, false, "없는 억양 코스입니다."),
    LEARNING_CARD_NOT_FOUND(HttpStatus.NOT_FOUND, false, "없는 대사 카드입니다."),
    // 순위표 별명 다시 뽑기의 하루 한도다 (§3.23, KAN-387). 내일이 되어야 풀리므로 retryable=false이고 Retry-After도 없다 -
    // TRANSLATION_DAILY_LIMIT_EXCEEDED와 같은 취급이다. 메시지에 횟수를 적지 않아 한도를 바꿔도 문구는 그대로다.
    LEARNING_ALIAS_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, false,
            "오늘은 별명을 더 바꿀 수 없습니다. 내일 다시 시도해 주세요."),

    // === TRANSLATION_* : 사투리 텍스트 번역 (§3.18, KAN-266) ===
    // 길이 초과와 번역 불가는 같은 입력으로 다시 보내도 결과가 같아 retryable=false다. 번역 불가의 메시지는 화면 문구
    // 그대로다 (2026-10-08 결정). LLM 호출 실패, 시간 초과, 사업자 무료 한도 소진(429)은 하나로 묶는다 - 클라이언트가 할
    // 일이 "잠시 뒤 다시"로 같고, 상류 사업자 사정을 클라이언트에 나눠 알릴 이유가 없다. 일일 한도 저장소(DB의 translation_quota 표) 장애도
    // 여기로 묶는다. 일일 한도 초과는 다음 날에야 풀리므로 RATE_RETAKE_EXCEEDED처럼 retryable=false다 (2026-10-15).
    TRANSLATION_TOO_LONG(HttpStatus.UNPROCESSABLE_CONTENT, false, "문장이 너무 깁니다. (최대 100자)"),
    TRANSLATION_REJECTED(HttpStatus.UNPROCESSABLE_CONTENT, false, "올바른 문장을 넣어주세요."),
    TRANSLATION_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, true, "번역을 할 수 없습니다. 잠시 뒤 다시 시도해 주세요."),
    // 웹은 「번역 횟수(N회)」를 읽어 한도 카드 본문을 해요체로 다시 쓴다 (KAN-361, TranslationService.CALL_LIMIT_MESSAGE 주석).
    TRANSLATION_DAILY_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, false, "오늘 번역 횟수(5회)를 다 썼습니다. 내일 다시 시도해 주세요."),

    // === SHARE_* : 카카오톡 공유 웹훅 (§3.8, KAN-164) ===
    // 호출자가 앱이 아니라 카카오 서버라 ADMIN_*처럼 §2.4 밖의 별도 묶음이다. 헤더 누락, 다른 스킴,
    // 키 불일치를 구분하지 않는다 - 카카오가 아닌 호출자에게 무엇이 틀렸는지 알려 줄 이유가 없다.
    SHARE_WEBHOOK_UNAUTHORIZED(HttpStatus.UNAUTHORIZED, false, "카카오 공유 웹훅 인증에 실패했습니다."),

    // === 공통 ===
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, false, "요청 값이 올바르지 않습니다."),
    RESOURCE_NOT_FOUND(HttpStatus.NOT_FOUND, false, "요청한 리소스를 찾을 수 없습니다."),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, false, "지원하지 않는 HTTP 메서드입니다."),
    MEDIA_TYPE_UNSUPPORTED(HttpStatus.UNSUPPORTED_MEDIA_TYPE, false, "지원하지 않는 요청 형식입니다."),
    REQUEST_REJECTED(HttpStatus.BAD_REQUEST, false, "요청을 처리할 수 없습니다."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, true, "일시적인 오류가 발생했습니다. 잠시 후 다시 시도해 주세요.");

    private final HttpStatus status;
    private final boolean retryable;
    private final String defaultMessage;

    ErrorCode(HttpStatus status, boolean retryable, String defaultMessage) {
        this.status = status;
        this.retryable = retryable;
        this.defaultMessage = defaultMessage;
    }

    public HttpStatus status() {
        return status;
    }

    public boolean retryable() {
        return retryable;
    }

    public String defaultMessage() {
        return defaultMessage;
    }
}
