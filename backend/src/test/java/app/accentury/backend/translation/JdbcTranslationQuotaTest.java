package app.accentury.backend.translation;

import app.accentury.backend.IntegrationTest;
import app.accentury.backend.common.AccenturyProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 번역 일일 한도의 DB 카운터 (KAN-266, KAN-382, 명세서 §3.18) - 한국 시각 자정 경계, 동시 요청, 만료 시각을 실제 PostgreSQL에서
 * 본다.
 */
class JdbcTranslationQuotaTest extends IntegrationTest {

    private static final int LIMIT = AccenturyProperties.Translation.DAILY_LIMIT;
    private static final int CALL_LIMIT = AccenturyProperties.Translation.DAILY_CALL_LIMIT;
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    @Autowired
    private JdbcClient jdbc;

    @Test
    void 다섯_칸을_잡으면_여섯_번째는_소진이고_돌려주면_다시_잡힌다() {
        JdbcTranslationQuota quota = quotaAt(today().atTime(12, 0));
        UUID user = UUID.randomUUID();
        TranslationQuota.Slot last = null;
        for (int used = 1; used <= LIMIT; used++) {
            last = quota.acquire(user);
            assertEquals(used, last.used());
        }
        assertEquals(0, last.remaining());
        assertThrows(TranslationQuota.Exhausted.class, () -> quota.acquire(user));

        quota.release(last);
        assertEquals(LIMIT, quota.acquire(user).used());
    }

    @Test
    void 한국_시각_자정에_새_하루가_된다() {
        UUID user = UUID.randomUUID();
        // UTC로는 같은 날(15:00 전후)이지만 KST로는 23:59와 다음 날 00:00이다.
        JdbcTranslationQuota beforeMidnight = quotaAt(today().atTime(23, 59));
        JdbcTranslationQuota afterMidnight = quotaAt(today().plusDays(1).atStartOfDay());
        for (int i = 0; i < LIMIT; i++) {
            beforeMidnight.acquire(user);
        }
        assertThrows(TranslationQuota.Exhausted.class, () -> beforeMidnight.acquire(user));

        assertEquals(1, afterMidnight.acquire(user).used());
    }

    @Test
    void 자정_전에_잡은_칸은_자정_뒤에_돌려줘도_그날_카운터로_간다() {
        UUID user = UUID.randomUUID();
        JdbcTranslationQuota beforeMidnight = quotaAt(today().atTime(23, 59, 59));
        TranslationQuota.Slot slot = beforeMidnight.acquire(user);
        JdbcTranslationQuota afterMidnight = quotaAt(today().plusDays(1).atTime(0, 0, 1));
        TranslationQuota.Slot today = afterMidnight.acquire(user);

        afterMidnight.release(slot);

        assertEquals(0, used(slot));
        assertEquals(1, used(today), "새 날의 카운터는 그대로다");
    }

    @Test
    void 남은_수는_성공한_때의_카운터로_계산한다() {
        // 칸 4와 5를 잡은 두 요청 가운데 4가 실패해 돌려준 뒤 5가 성공하면, 5가 잡을 때의 값(0)이 아니라 1이 남는다.
        JdbcTranslationQuota quota = quotaAt(today().atTime(12, 0));
        UUID user = UUID.randomUUID();
        for (int i = 0; i < LIMIT - 2; i++) {
            quota.acquire(user);
        }
        TranslationQuota.Slot fourth = quota.acquire(user);
        TranslationQuota.Slot fifth = quota.acquire(user);
        assertEquals(0, fifth.remaining());

        quota.release(fourth);

        assertEquals(1, quota.remaining(fifth));
    }

    @Test
    void 돌려줄_칸이_없으면_0_아래로_내려가지_않는다() {
        JdbcTranslationQuota quota = quotaAt(today().atTime(12, 0));
        TranslationQuota.Slot slot = quota.acquire(UUID.randomUUID());
        quota.release(slot);
        quota.release(slot);
        assertEquals(0, used(slot));
    }

    @Test
    void 카운터는_다음_날_한국_시각_01시에_만료된다() {
        JdbcTranslationQuota quota = quotaAt(today().atTime(12, 0));
        TranslationQuota.Slot slot = quota.acquire(UUID.randomUUID());

        assertEquals(today().plusDays(1).atTime(1, 0).atZone(KST).toInstant(), expiresAt(slot).toInstant());
    }

    @Test
    void 동시에_몰려도_다섯_칸만_잡힌다() throws Exception {
        JdbcTranslationQuota quota = quotaAt(today().atTime(12, 0));
        UUID user = UUID.randomUUID();
        Callable<Boolean> attempt = () -> {
            try {
                quota.acquire(user);
                return true;
            } catch (TranslationQuota.Exhausted e) {
                return false;
            }
        };
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<Boolean>> results = pool.invokeAll(Collections.nCopies(20, attempt));
            long acquired = 0;
            for (Future<Boolean> result : results) {
                if (result.get()) {
                    acquired++;
                }
            }
            assertEquals(LIMIT, acquired);
        } finally {
            pool.shutdown();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void 돌려준_칸의_호출_수는_남아_상한_다음은_소진이고_성공_칸은_그대로다() {
        JdbcTranslationQuota quota = quotaAt(today().atTime(12, 0));
        UUID user = UUID.randomUUID();
        TranslationQuota.Slot last = null;
        for (int i = 0; i < CALL_LIMIT; i++) {
            last = quota.acquire(user);
            quota.release(last);
        }

        TranslationQuota.Exhausted exhausted = assertThrows(TranslationQuota.Exhausted.class, () -> quota.acquire(user));
        assertTrue(exhausted.callLimit(), "성공 칸이 아니라 호출 수 상한이다");

        assertEquals(0, used(last), "거절 호출은 성공 칸을 쓰지 않는다");
        assertEquals(CALL_LIMIT, calls(last), "상한에 걸린 요청은 LLM을 부르지 않으니 호출 수에 남지 않는다");
    }

    @Test
    void Gemini에_닿지_않은_호출은_돌려줘_상한에_세지_않고_0_아래로_내려가지_않는다() {
        JdbcTranslationQuota quota = quotaAt(today().atTime(12, 0));
        UUID user = UUID.randomUUID();
        TranslationQuota.Slot last = null;
        for (int i = 0; i < CALL_LIMIT + 1; i++) {
            last = quota.acquire(user);
            quota.releaseCall(last);
            quota.release(last);
        }

        assertEquals(0, calls(last), "설정 오류와 연결 실패는 계정의 호출로 남지 않는다 (KAN-361)");
        assertEquals(0, used(last));
        quota.releaseCall(last);
        assertEquals(0, calls(last));
    }

    @Test
    void 호출_상한에_걸리면_성공_칸을_되돌린다() {
        JdbcTranslationQuota quota = quotaAt(today().atTime(12, 0));
        UUID user = UUID.randomUUID();
        TranslationQuota.Slot held = quota.acquire(user);
        for (int i = 1; i < CALL_LIMIT; i++) {
            quota.release(quota.acquire(user));
        }

        assertThrows(TranslationQuota.Exhausted.class, () -> quota.acquire(user));

        assertEquals(1, used(held), "먼저 잡은 칸만 남는다");
    }

    @Test
    void 성공_칸이_없어_거절된_요청은_호출_수를_쓰지_않는다() {
        JdbcTranslationQuota quota = quotaAt(today().atTime(12, 0));
        UUID user = UUID.randomUUID();
        TranslationQuota.Slot last = null;
        for (int i = 0; i < LIMIT; i++) {
            last = quota.acquire(user);
        }

        TranslationQuota.Exhausted exhausted = assertThrows(TranslationQuota.Exhausted.class, () -> quota.acquire(user));
        assertFalse(exhausted.callLimit());

        assertEquals(LIMIT, calls(last));
    }

    @Test
    void 호출_수도_한국_시각_자정에_새_하루가_된다() {
        UUID user = UUID.randomUUID();
        JdbcTranslationQuota beforeMidnight = quotaAt(today().atTime(23, 59));
        JdbcTranslationQuota afterMidnight = quotaAt(today().plusDays(1).atStartOfDay());
        TranslationQuota.Slot last = null;
        for (int i = 0; i < CALL_LIMIT; i++) {
            last = beforeMidnight.acquire(user);
            beforeMidnight.release(last);
        }
        assertThrows(TranslationQuota.Exhausted.class, () -> beforeMidnight.acquire(user));

        TranslationQuota.Slot nextDay = afterMidnight.acquire(user);
        assertEquals(1, nextDay.used());
        assertEquals(1, calls(nextDay), "새 날은 호출 수도 새로 센다");
        assertEquals(CALL_LIMIT, calls(last), "지난날의 행은 만료까지 그대로다");
    }

    @Test
    void 동시에_몰려도_호출_수는_상한을_넘지_않는다() throws Exception {
        JdbcTranslationQuota quota = quotaAt(today().atTime(12, 0));
        UUID user = UUID.randomUUID();
        Callable<Boolean> attempt = () -> {
            try {
                quota.release(quota.acquire(user));
                return true;
            } catch (TranslationQuota.Exhausted e) {
                return false;
            }
        };
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            long passed = 0;
            for (Future<Boolean> result : pool.invokeAll(Collections.nCopies(CALL_LIMIT * 3, attempt))) {
                if (result.get()) {
                    passed++;
                }
            }
            assertEquals(CALL_LIMIT, passed);
        } finally {
            pool.shutdown();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void 남은_수는_호출_수가_먼저_바닥나면_그쪽을_따른다() {
        JdbcTranslationQuota quota = quotaAt(today().atTime(12, 0));
        UUID user = UUID.randomUUID();
        for (int i = 0; i < CALL_LIMIT - 3; i++) {
            quota.release(quota.acquire(user));
        }
        TranslationQuota.Slot slot = quota.acquire(user);

        // 성공 칸은 4개 남았지만 호출은 2번 남았다 - 그 둘이 다 성공해야 2건이다.
        assertEquals(LIMIT - 1, slot.remaining(), "잡을 때의 값은 성공 칸만 본다");
        assertEquals(2, quota.remaining(slot));
    }

    /** 칸이 가리키는 행의 성공 칸 수. */
    private int used(TranslationQuota.Slot slot) {
        return column(slot, "used", Integer.class);
    }

    /** 칸이 가리키는 행의 LLM 호출 수. */
    private int calls(TranslationQuota.Slot slot) {
        return column(slot, "calls", Integer.class);
    }

    private Timestamp expiresAt(TranslationQuota.Slot slot) {
        return column(slot, "expires_at", Timestamp.class);
    }

    /** 칸의 키({@code {userId}:{yyyyMMdd}})로 그 행의 열 하나를 읽는다. */
    private <T> T column(TranslationQuota.Slot slot, String column, Class<T> type) {
        String[] parts = slot.key().split(":");
        return jdbc.sql("select " + column + " from translation_quota where user_id = :userId and day = :day")
                .param("userId", UUID.fromString(parts[0]))
                .param("day", LocalDate.parse(parts[1], java.time.format.DateTimeFormatter.BASIC_ISO_DATE))
                .query(type)
                .single();
    }

    /**
     * 시계를 KST 시각에 고정한다. 날짜는 실행 당일 기준이다 - 행의 만료는 조회가 보지 않으므로(정리 잡만 본다) 지난 날짜여도
     * 되지만, 원래 테스트와 같은 날짜를 쓴다.
     */
    private JdbcTranslationQuota quotaAt(LocalDateTime kst) {
        return new JdbcTranslationQuota(jdbc, Clock.fixed(kst.atZone(KST).toInstant(), ZoneOffset.UTC));
    }

    private static LocalDate today() {
        return LocalDate.now(KST);
    }
}
