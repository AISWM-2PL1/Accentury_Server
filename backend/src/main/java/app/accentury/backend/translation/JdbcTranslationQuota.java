package app.accentury.backend.translation;

import app.accentury.backend.common.AccenturyProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.UUID;

/**
 * 번역 일일 한도의 DB 카운터 (KAN-266, KAN-382, 명세서 §2.5, §3.18).
 * <p>
 * 다른 요청 제한({@code RateLimits})과 달리 메모리가 아니라 DB에서 센다 - 메모리로 세면 backend 태스크 수만큼 풀리고
 * 재배포 때 0으로 돌아가 하루 5건이 지켜지지 않는다. 한 계정의 하루가 {@code translation_quota} 표의 한 행이고(V23),
 * 성공 칸 수({@code used})와 LLM 호출 수({@code calls}, KAN-322)를 함께 센다. 날짜는 한국 시각이고 행은 다음 날 KST
 * 01시에 만료되며 {@code ExpiredRowSweeper}가 지운다. 하루가 바뀌면 새 행으로 세므로 만료는 정리용이고, 1시간 여유는
 * 자정 직전에 잡은 칸을 자정 뒤에 돌려줄 때 행이 이미 지워져 있지 않게 한다. 2026-12 전까지는 Redis 키 둘(trq, trc)이었다.
 * <p>
 * 칸 하나를 잡는 것은 한 문장이다 - 행이 없으면 성공 칸과 호출 수를 1로 만들고, 있으면 둘 다 상한 아래일 때만 하나씩
 * 올린다. {@code on conflict}가 그 행을 잠그므로 동시 요청이 함께 통과하지 못한다. 요청이 Gemini에 닿지 않은 실패만
 * {@link #releaseCall}이 호출 수를 하나 돌려준다 (KAN-361).
 */
@Component
class JdbcTranslationQuota implements TranslationQuota {

    private static final Logger log = LoggerFactory.getLogger(JdbcTranslationQuota.class);

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final LocalTime EXPIRE_AT = LocalTime.of(1, 0);

    private final JdbcClient jdbc;
    private final Clock clock;

    @Autowired
    JdbcTranslationQuota(JdbcClient jdbc) {
        this(jdbc, Clock.systemUTC());
    }

    JdbcTranslationQuota(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public Slot acquire(UUID userId) {
        LocalDate today = LocalDate.now(clock.withZone(KST));
        Timestamp expiresAt = Timestamp.from(today.plusDays(1).atTime(EXPIRE_AT).atZone(KST).toInstant());
        Optional<Integer> used;
        try {
            used = jdbc.sql("""
                            insert into translation_quota (user_id, day, used, calls, expires_at)
                            values (:userId, :day, 1, 1, :expiresAt)
                            on conflict (user_id, day) do update
                                set used = translation_quota.used + 1, calls = translation_quota.calls + 1
                                where translation_quota.used < :limit and translation_quota.calls < :callLimit
                            returning used
                            """)
                    .param("userId", userId)
                    .param("day", today)
                    .param("expiresAt", expiresAt)
                    .param("limit", AccenturyProperties.Translation.DAILY_LIMIT)
                    .param("callLimit", AccenturyProperties.Translation.DAILY_CALL_LIMIT)
                    .query(Integer.class)
                    .optional();
        } catch (DataAccessException e) {
            // 연결 실패, 시간 초과가 전부 여기로 온다.
            log.error("번역 한도 저장소(DB) 호출 실패 - {}", e.getClass().getSimpleName());
            throw new StoreUnavailable(e.getClass().getSimpleName());
        }
        if (used.isPresent()) {
            return new Slot(key(userId, today), used.get());
        }
        // 거절이다. 어느 상한에 걸렸는지는 429의 문구를 가르는 데만 쓰므로, 다시 읽기가 실패하면 성공 칸 소진으로 답한다 -
        // 한도 판정은 이미 끝났으니 503으로 바꾸지 않는다 (KAN-382 리뷰).
        Counts counts;
        try {
            counts = read(userId, today).orElse(null);
        } catch (DataAccessException e) {
            log.warn("번역 한도 거절 뒤 다시 읽기 실패 - 성공 칸 소진으로 답한다 ({})", e.getClass().getSimpleName());
            counts = null;
        }
        if (counts != null && counts.used() < AccenturyProperties.Translation.DAILY_LIMIT) {
            log.warn("번역 일일 호출 상한 도달 - 성공 칸이 남았는데 LLM 호출을 다 썼다");
            throw new Exhausted(true);
        }
        throw new Exhausted();
    }

    @Override
    public void release(Slot slot) {
        try {
            jdbc.sql("""
                            update translation_quota set used = used - 1
                            where user_id = :userId and day = :day and used > 0
                            """)
                    .param("userId", userIdOf(slot))
                    .param("day", dayOf(slot))
                    .update();
        } catch (DataAccessException e) {
            log.warn("번역 한도 칸 반환 실패 - 그 칸은 자정까지 잃는다 ({})", e.getClass().getSimpleName());
        }
    }

    @Override
    public void releaseCall(Slot slot) {
        try {
            jdbc.sql("""
                            update translation_quota set calls = calls - 1
                            where user_id = :userId and day = :day and calls > 0
                            """)
                    .param("userId", userIdOf(slot))
                    .param("day", dayOf(slot))
                    .update();
        } catch (DataAccessException e) {
            log.warn("번역 호출 수 반환 실패 - 그 호출은 자정까지 남는다 ({})", e.getClass().getSimpleName());
        }
    }

    @Override
    public int remaining(Slot slot) {
        Optional<Counts> counts;
        try {
            counts = read(userIdOf(slot), dayOf(slot));
        } catch (DataAccessException e) {
            log.warn("번역 한도 다시 읽기 실패 - 잡을 때의 값으로 답한다 ({})", e.getClass().getSimpleName());
            return slot.remaining();
        }
        return counts.map(c -> Math.min(Slot.remainingAfter(c.used()), Slot.callsRemainingAfter(c.calls())))
                .orElseGet(slot::remaining);
    }

    private record Counts(int used, int calls) {
    }

    private Optional<Counts> read(UUID userId, LocalDate day) {
        return jdbc.sql("select used, calls from translation_quota where user_id = :userId and day = :day")
                .param("userId", userId)
                .param("day", day)
                .query((rs, row) -> new Counts(rs.getInt("used"), rs.getInt("calls")))
                .optional();
    }

    /** 칸의 키 - {@code {userId}:{yyyyMMdd}}. 자정을 넘겨 돌려줘도 잡은 날의 행을 가리키도록 날짜를 싣는다. */
    static String key(UUID userId, LocalDate day) {
        return userId + ":" + day.format(DateTimeFormatter.BASIC_ISO_DATE);
    }

    private static UUID userIdOf(Slot slot) {
        return UUID.fromString(slot.key().substring(0, slot.key().indexOf(':')));
    }

    private static LocalDate dayOf(Slot slot) {
        return LocalDate.parse(slot.key().substring(slot.key().indexOf(':') + 1), DateTimeFormatter.BASIC_ISO_DATE);
    }
}
