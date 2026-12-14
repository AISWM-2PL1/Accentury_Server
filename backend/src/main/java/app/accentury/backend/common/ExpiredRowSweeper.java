package app.accentury.backend.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.concurrent.TimeUnit;

/**
 * 만료된 Refresh 토큰과 하루 한도 카운터 행을 지운다 (KAN-382, 명세서 §2.1, §5.5).
 * <p>
 * Redis TTL이 하던 일이다. 세 표({@code refresh_token}, {@code guest_issue_quota}, {@code translation_quota}, V23)는
 * 행마다 {@code expires_at}이 있다. Refresh는 읽을 때도 만료가 지난 행을 없는 것으로 보고, 두 카운터는 날짜가 키라 지난 날의
 * 행을 읽지 않는다. 여기서는 그 행을 실제로 지워 표가 끝없이 커지지 않게 하고, 방침이 고지한 시각(로그인 토큰은 발급
 * 30일 뒤, 카운터는 다음 날 오전 1시)에서 10분 안에 사라지게 한다. 태스크가 여럿이면 각자 돌지만 같은 행을 지우는 것이라 겹쳐도 해가 없다.
 */
@Component
class ExpiredRowSweeper {

    private static final Logger log = LoggerFactory.getLogger(ExpiredRowSweeper.class);

    private final JdbcClient jdbc;
    private final Clock clock;

    @Autowired
    ExpiredRowSweeper(JdbcClient jdbc) {
        this(jdbc, Clock.systemUTC());
    }

    /** 테스트가 시각을 고정하는 자리. */
    ExpiredRowSweeper(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** 다른 정리 잡(임시 음성 5분, 세션 10분, 분석 15분 등 지연)과 시작 시점만 어긋나게 둔다. */
    @Scheduled(initialDelay = 7, fixedDelay = 10, timeUnit = TimeUnit.MINUTES)
    void sweep() {
        Timestamp now = Timestamp.from(clock.instant());
        int tokens = jdbc.sql("delete from refresh_token where expires_at <= :now").param("now", now).update();
        int guestQuotas = jdbc.sql("delete from guest_issue_quota where expires_at <= :now").param("now", now).update();
        int translationQuotas = jdbc.sql("delete from translation_quota where expires_at <= :now")
                .param("now", now)
                .update();
        if (tokens + guestQuotas + translationQuotas > 0) {
            log.info("만료 행 삭제 - Refresh 토큰 {}건, 게스트 발급 카운터 {}건, 번역 한도 카운터 {}건",
                    tokens, guestQuotas, translationQuotas);
        }
    }
}
