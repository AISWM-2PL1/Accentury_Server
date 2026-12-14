package app.accentury.backend.translation;

import app.accentury.backend.PropertiesFixture;
import app.accentury.backend.auth.AppUser;
import app.accentury.backend.common.AccenturyProperties;
import app.accentury.backend.common.ApiException;
import app.accentury.backend.common.ErrorCode;
import app.accentury.backend.common.RateLimits;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 번역과 일일 한도 칸의 짝 (KAN-266, 명세서 §3.18) - 성공만 칸을 쓰고, 그 밖의 끝은 잡은 칸을 돌려주며, 카운터 저장소
 * 장애는 LLM 없이 503이다. 카운터 저장소(DB) 장애는 API 테스트로 만들기 어렵다 - DB가 죽으면 로그인부터 실패해 Access
 * 토큰을 받을 수 없다. 호출 수 상한과 분당 제한은 KAN-322다.
 */
class TranslationServiceQuotaTest {

    private static final int RATE_LIMIT = PropertiesFixture.defaults().translation().rateLimitPerMinute();

    private final UUID userId = UUID.randomUUID();
    private final FakeQuota quota = new FakeQuota();
    private final List<String> llmInputs = new CopyOnWriteArrayList<>();
    private final List<TranslationRecord> records = new CopyOnWriteArrayList<>();
    private Function<String, DialectTranslator.Reply> llm = DialectTranslator.Reply::translated;

    private final DialectTranslator translator = new DialectTranslator() {
        @Override
        public Reply translate(String text, TranslationDirection direction) {
            llmInputs.add(text);
            return llm.apply(text);
        }

        @Override
        public String model() {
            return "fake-model";
        }

        @Override
        public boolean configured() {
            return true;
        }
    };

    /** 칸과 호출 수의 규칙만 보는 서비스 - 분당 제한은 아래 전용 테스트가 실제 한도로 본다. */
    private final TranslationService service = serviceWith(mock(RateLimits.class));

    @Test
    void 성공하면_칸을_돌려주지_않고_남은_수를_준다() {
        quota.used = 2;
        TranslationResponse response = translate("밥 먹었어?");
        assertEquals(2, response.remaining(), "이 번역이 세 번째다");
        assertEquals(1, quota.acquired);
        assertTrue(quota.released.isEmpty());
    }

    @Test
    void LLM_실패와_번역_불가는_잡은_칸을_돌려준다() {
        llm = text -> {
            throw new DialectTranslator.Unavailable("timeout");
        };
        assertCode(ErrorCode.TRANSLATION_UNAVAILABLE, () -> translate("밥 먹었어?"));
        llm = text -> DialectTranslator.Reply.of(DialectTranslator.Kind.REFUSED);
        assertCode(ErrorCode.TRANSLATION_REJECTED, () -> translate("심한 욕설이 들어간 문장"));

        assertEquals(2, quota.released.size());
    }

    @Test
    void 예상하지_못한_예외도_잡은_칸을_돌려준다() {
        llm = text -> {
            throw new IllegalStateException("버그");
        };
        assertThrows(IllegalStateException.class, () -> translate("밥 먹었어?"));
        assertEquals(1, quota.released.size());
    }

    @Test
    void 호출_전_거절은_칸을_잡지도_않는다_키가_없는_배포도_같다() {
        for (TranslationService target : List.of(service, unconfiguredService())) {
            assertCode(ErrorCode.TRANSLATION_TOO_LONG, () -> translate(target, "가".repeat(101)));
            assertCode(ErrorCode.TRANSLATION_REJECTED, () -> translate(target, "ㅓㅗㅁ니ㅏㅓㅗㅁㅇ니랑노라ㅣㅓ"));
        }
        assertEquals(0, quota.acquired);
    }

    @Test
    void Gemini에_닿았을_수_있는_LLM_실패는_칸만_돌려주고_호출_수는_남긴다() {
        llm = text -> {
            throw new DialectTranslator.Unavailable("timeout", true);
        };
        assertCode(ErrorCode.TRANSLATION_UNAVAILABLE, () -> translate("밥 먹었어?"));

        assertEquals(1, quota.released.size(), "성공 칸은 돌려준다");
        assertEquals(1, quota.calls, "RPD를 썼을 수 있는 호출은 하루 호출 수에 남는다 (KAN-322)");
        assertEquals(0, quota.callsReleased);
    }

    @Test
    void Gemini에_닿지_않은_실패는_호출_수도_돌려줘_스물한_번째도_429가_아니다() {
        llm = text -> {
            throw new DialectTranslator.Unavailable("status 403", false);
        };
        int requests = AccenturyProperties.Translation.DAILY_CALL_LIMIT + 1;
        for (int i = 0; i < requests; i++) {
            assertCode(ErrorCode.TRANSLATION_UNAVAILABLE, () -> translate("밥 먹었어?"));
        }

        assertEquals(0, quota.calls, "키, 모델 이름 오류와 연결 실패로 계정이 그날 잠기지 않는다 (KAN-361)");
        assertEquals(requests, quota.callsReleased);
        assertEquals(0, quota.used);
        assertTrue(records.stream().allMatch(r -> r.result() == TranslationResult.LLM_FAILED));
    }

    @Test
    void 카운터_저장소_장애는_LLM_없이_503이고_LLM_FAILED로_기록한다() {
        quota.down = true;
        assertCode(ErrorCode.TRANSLATION_UNAVAILABLE, () -> translate("밥 먹었어?"));

        assertTrue(llmInputs.isEmpty());
        assertEquals(1, records.size());
        assertEquals(TranslationResult.LLM_FAILED, records.get(0).result());
        assertNull(records.get(0).llmMs());
        assertTrue(quota.released.isEmpty(), "잡은 칸이 없으니 돌려줄 것도 없다");
    }

    @Test
    void 키가_없는_배포는_칸도_호출_수도_쓰지_않고_503이다() {
        TranslationService unconfigured = unconfiguredService();
        int requests = AccenturyProperties.Translation.DAILY_CALL_LIMIT + 1;
        for (int i = 0; i < requests; i++) {
            assertCode(ErrorCode.TRANSLATION_UNAVAILABLE, () -> translate(unconfigured, "밥 먹었어?"));
        }

        assertEquals(0, quota.calls, "칸을 잡지 않아 부르지 않은 LLM 호출을 세지 않는다 (KAN-361)");
        assertEquals(requests, records.size(), "호출 상한을 넘겨도 429가 아니라 503이고 전부 기록된다");
        assertTrue(records.stream().allMatch(r -> r.result() == TranslationResult.LLM_FAILED));
        assertTrue(records.stream().allMatch(r -> r.llmMs() == null), "LLM을 부르지 않았다");
    }

    @Test
    void 소진이면_LLM_없이_429이고_LIMITED로_기록한다() {
        quota.used = 5;
        ApiException limited = assertThrows(ApiException.class, () -> translate("밥 먹었어?"));
        assertEquals(ErrorCode.TRANSLATION_DAILY_LIMIT_EXCEEDED, limited.code());
        assertEquals(ErrorCode.TRANSLATION_DAILY_LIMIT_EXCEEDED.defaultMessage(), limited.getMessage());

        assertTrue(llmInputs.isEmpty());
        assertEquals(TranslationResult.LIMITED, records.get(0).result());
    }

    @Test
    void 거절이_연속으로_와도_칸은_그대로이고_호출_상한_다음은_LLM_없이_429다() {
        llm = text -> DialectTranslator.Reply.of(DialectTranslator.Kind.REFUSED);
        int limit = AccenturyProperties.Translation.DAILY_CALL_LIMIT;
        for (int i = 0; i < limit; i++) {
            assertCode(ErrorCode.TRANSLATION_REJECTED, () -> translate("심한 욕설이 들어간 문장"));
        }
        assertEquals(0, quota.used, "거절된 번역은 성공 칸을 쓰지 않는다");
        assertEquals(limit, quota.calls, "호출 수는 돌려주지 않는다");

        ApiException limited = assertThrows(ApiException.class, () -> translate("심한 욕설이 들어간 문장"));
        assertEquals(ErrorCode.TRANSLATION_DAILY_LIMIT_EXCEEDED, limited.code());
        assertEquals("오늘 번역 요청 횟수(20회)를 다 썼습니다. 내일 다시 시도해 주세요.", limited.getMessage(),
                "성공이 5건 미만이니 「5회를 다 썼다」고 하지 않는다");

        assertEquals(limit, llmInputs.size(), "상한 다음 요청은 LLM을 부르지 않는다");
        assertEquals(TranslationResult.LIMITED, records.getLast().result());
    }

    @Test
    void 분당_한도를_넘으면_칸도_기록도_LLM도_없이_429다() {
        TranslationService limited = serviceWith(realRateLimits());
        llm = text -> DialectTranslator.Reply.of(DialectTranslator.Kind.REFUSED);
        for (int i = 0; i < RATE_LIMIT; i++) {
            assertCode(ErrorCode.TRANSLATION_REJECTED, () -> translate(limited, "밥 먹었어?"));
        }
        records.clear();
        llmInputs.clear();
        int acquired = quota.acquired;

        assertCode(ErrorCode.RATE_LIMITED, () -> translate(limited, "밥 먹었어?"));

        assertTrue(llmInputs.isEmpty());
        assertTrue(records.isEmpty(), "분당 제한을 넘긴 요청은 기록하지 않는다");
        assertEquals(acquired, quota.acquired);
    }

    @Test
    void 분당_제한은_길이_초과도_세어_기록이_쌓이지_않게_한다() {
        TranslationService limited = serviceWith(realRateLimits());
        for (int i = 0; i < RATE_LIMIT; i++) {
            assertCode(ErrorCode.TRANSLATION_TOO_LONG, () -> translate(limited, "가".repeat(101)));
        }
        records.clear();

        assertCode(ErrorCode.RATE_LIMITED, () -> translate(limited, "가".repeat(101)));

        assertTrue(records.isEmpty());
    }

    @Test
    void 형식이_틀린_요청은_분당_제한을_쓰지_않는다() {
        TranslationService limited = serviceWith(realRateLimits());
        for (int i = 0; i <= RATE_LIMIT; i++) {
            assertCode(ErrorCode.VALIDATION_FAILED, () -> translate(limited, "   "));
        }

        assertEquals(4, translate(limited, "밥 먹었어?").remaining());
    }

    private TranslationService serviceWith(RateLimits rateLimits) {
        return serviceWith(translator, rateLimits);
    }

    private TranslationService serviceWith(DialectTranslator target, RateLimits rateLimits) {
        return new TranslationService(target, quota, records::add, rateLimits, Clock.systemUTC(),
                new SimpleMeterRegistry());
    }

    /** API 키가 없는 배포의 번역기를 꽂은 서비스 (KAN-361). */
    private TranslationService unconfiguredService() {
        return serviceWith(TranslationConfig.unconfigured("fake-model"), mock(RateLimits.class));
    }

    private static RateLimits realRateLimits() {
        return new RateLimits(PropertiesFixture.defaults(), new SimpleMeterRegistry());
    }

    private TranslationResponse translate(String text) {
        return translate(service, text);
    }

    private TranslationResponse translate(TranslationService target, String text) {
        AppUser user = mock(AppUser.class);
        when(user.id()).thenReturn(userId);
        return target.translate(user, new TranslationRequest(text, null));
    }

    private static void assertCode(ErrorCode expected, Runnable call) {
        ApiException e = assertThrows(ApiException.class, call::run);
        assertEquals(expected, e.code());
    }

    /** 메모리 카운터 - 잡고 돌려준 것을 적어 둔다. */
    private static final class FakeQuota implements TranslationQuota {

        int used;
        int acquired;
        int calls;
        int callsReleased;
        boolean down;
        final List<Slot> released = new ArrayList<>();

        @Override
        public Slot acquire(UUID userId) {
            if (down) {
                throw new StoreUnavailable("down");
            }
            if (used >= AccenturyProperties.Translation.DAILY_LIMIT) {
                throw new Exhausted();
            }
            if (calls >= AccenturyProperties.Translation.DAILY_CALL_LIMIT) {
                throw new Exhausted(true);
            }
            acquired++;
            calls++;
            return new Slot("trq:test", ++used);
        }

        @Override
        public void release(Slot slot) {
            released.add(slot);
            used--;
        }

        @Override
        public void releaseCall(Slot slot) {
            callsReleased++;
            calls = Math.max(calls - 1, 0);
        }

        @Override
        public int remaining(Slot slot) {
            return Math.min(Slot.remainingAfter(used), Slot.callsRemainingAfter(calls));
        }
    }
}
