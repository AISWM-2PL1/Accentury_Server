package app.accentury.backend.learning;

import app.accentury.backend.auth.AppUserRepository;
import app.accentury.backend.common.AccenturyProperties;
import app.accentury.backend.common.ApiException;
import app.accentury.backend.common.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.random.RandomGenerator;

/**
 * 순위표에 보이는 계정의 자동 별명 (KAN-387, V25 {@code leaderboard_alias}, 명세서 §3.23).
 * <p>
 * 별명은 서버가 짓는다 ({@link LeaderboardAliasWords}). 계정당 하나이고 계정끼리 겹치지 않는다 - 유일 제약이 막고, 겹치는
 * 후보가 나오면 다른 후보를 뽑는다. 로그인 제공자가 준 닉네임({@code app_user.nickname})은 쓰지 않고 건드리지 않는다.
 * <p>
 * <b>생기는 때는 셋이다.</b> 학습 점수가 처음 적립될 때 같은 트랜잭션에서({@link LearningPoints}), 점수가 없는 계정이 순위를
 * 처음 조회할 때({@link Leaderboard}), 별명을 다시 뽑을 때다. 그래서 점수가 있는 계정은 별명이 있다.
 * <p>
 * <b>탈퇴와 겹치지 않게 한다.</b> 만들기는 계정 행의 공유 잠금 아래 한 문장이라({@link LearningAttendance#record}와 같은
 * 규율) 탈퇴가 먼저면 넣지 않고, 넣기가 먼저면 탈퇴가 {@link LearningRecords#purge}로 지운다. 다시 뽑기는 다른 쓰기
 * 트랜잭션처럼 계정 행 잠금으로 시작한다 - 같은 계정의 다시 뽑기가 겹쳐도 하루 한도를 넘겨 세지 않는다.
 * <p>
 * 로그에는 계정 id만 남기고 별명은 남기지 않는다.
 */
@Component
public class LeaderboardAliases {

    private static final Logger log = LoggerFactory.getLogger(LeaderboardAliases.class);

    /** 겹치는 후보가 나올 때 다시 뽑는 횟수. 조합이 계정 수보다 훨씬 많아 한두 번이면 끝난다. */
    private static final int MAX_CANDIDATES = 20;

    /** 다른 계정과 같은 순간 같은 별명을 고른 다시 뽑기를 처음부터 다시 하는 횟수. */
    private static final int MAX_REROLL_ATTEMPTS = 3;

    private final JdbcClient jdbc;
    private final AppUserRepository users;
    private final TransactionTemplate transactionTemplate;
    private final RandomGenerator random;
    private final Clock clock;

    @Autowired
    LeaderboardAliases(JdbcClient jdbc, AppUserRepository users, TransactionTemplate transactionTemplate) {
        this(jdbc, users, transactionTemplate, new SecureRandom(), Clock.systemUTC());
    }

    /** 테스트가 후보의 순서와 날짜를 고정하는 자리. */
    LeaderboardAliases(JdbcClient jdbc, AppUserRepository users, TransactionTemplate transactionTemplate,
                       RandomGenerator random, Clock clock) {
        this.jdbc = jdbc;
        this.users = users;
        this.transactionTemplate = transactionTemplate;
        this.random = random;
        this.clock = clock;
    }

    /** 계정의 별명 - 아직 없으면 빈 값이다. 읽기만 한다. */
    public Optional<String> find(UUID userId) {
        return jdbc.sql("select alias from leaderboard_alias where user_id = :userId")
                .param("userId", userId)
                .query(String.class)
                .optional();
    }

    /**
     * 계정의 별명을 돌려주고, 없으면 지어서 넣는다. 트랜잭션 안에서도 밖에서도 부를 수 있다 (넣기는 한 문장이다).
     *
     * @return 별명 - 그 사이 탈퇴한 계정이면 빈 값
     * @throws IllegalStateException 후보가 {@value #MAX_CANDIDATES}번 연속 겹쳤다 - 낱말을 늘려야 한다
     */
    public Optional<String> ensure(UUID userId) {
        Optional<String> existing = find(userId);
        if (existing.isPresent()) {
            return existing;
        }
        Timestamp now = Timestamp.from(now());
        for (int i = 0; i < MAX_CANDIDATES; i++) {
            String candidate = LeaderboardAliasWords.random(random);
            // 충돌 대상을 적지 않는다 - 계정에 이미 행이 있어도(겹친 요청), 후보가 남의 별명이어도 조용히 넘어간다.
            jdbc.sql("""
                            insert into leaderboard_alias (user_id, alias, created_at, updated_at)
                            select :userId, :alias, :now, :now
                            where exists (select 1 from app_user where id = :userId and deleted_at is null for share)
                            on conflict do nothing
                            """)
                    .param("userId", userId)
                    .param("alias", candidate)
                    .param("now", now)
                    .update();
            existing = find(userId);
            if (existing.isPresent()) {
                return existing;
            }
            if (!alive(userId)) {
                // 넣지 못했고 별명도 없다 - 그 사이 탈퇴한 계정이다.
                return Optional.empty();
            }
            // 살아 있는 계정인데 넣지 못했다 - 후보가 다른 계정의 별명이다. 다음 후보를 뽑는다. 후보가 쓰이는지를 다시
            // 읽어 가리지 않는다 - 그 사이 상대가 별명을 바꾸면 살아 있는 계정을 탈퇴로 잘못 본다.
        }
        throw new IllegalStateException("별명 후보가 " + MAX_CANDIDATES + "번 연속 겹쳤다 - 낱말을 늘려야 한다");
    }

    /**
     * 별명을 지금과 다른 것으로 다시 뽑는다. 계정당 하루(KST) {@link AccenturyProperties.Learning#ALIAS_REROLL_DAILY_LIMIT}번까지다.
     *
     * @return 새 별명
     * @throws ApiException 429 {@code LEARNING_ALIAS_LIMIT_EXCEEDED} - 오늘 한도를 다 썼다 /
     *                      401 {@code AUTH_TOKEN_INVALID} - 그 사이 탈퇴한 계정이다
     * @throws IllegalStateException 후보가 계속 겹쳤다 - 예외 문구에 별명을 싣지 않는다
     */
    public String reroll(UUID userId) {
        for (int attempt = 1; ; attempt++) {
            try {
                return Objects.requireNonNull(transactionTemplate.execute(tx -> rerollOnce(userId)));
            } catch (DuplicateKeyException e) {
                // 비어 있는 것을 확인한 후보를 다른 계정이 같은 순간 가져갔다 - 유일 제약이 막았으니 처음부터 다시 한다.
                if (attempt >= MAX_REROLL_ATTEMPTS) {
                    // 원래 예외를 싣지 않는다 - DB의 오류 문구에 겹친 별명이 들어 있어, 그대로 던지면 로그에 별명이 남는다.
                    throw new IllegalStateException(
                            "별명 다시 뽑기가 " + MAX_REROLL_ATTEMPTS + "번 연속 다른 계정과 같은 후보를 골랐다");
                }
            }
        }
    }

    private String rerollOnce(UUID userId) {
        // 첫 잠금 - 탈퇴와 이 계정의 다른 다시 뽑기를 줄 세운다.
        users.lockActive(userId).orElseThrow(() -> new ApiException(ErrorCode.AUTH_TOKEN_INVALID));
        String current = ensure(userId).orElseThrow(() -> new ApiException(ErrorCode.AUTH_TOKEN_INVALID));
        LocalDate today = LearningAttendance.attendanceDate(clock.instant());
        int usedToday = jdbc.sql("select rerolled_on, reroll_count from leaderboard_alias where user_id = :userId")
                .param("userId", userId)
                .query((rs, rowNum) -> {
                    Date rerolledOn = rs.getDate("rerolled_on");
                    return rerolledOn != null && rerolledOn.toLocalDate().equals(today) ? rs.getInt("reroll_count") : 0;
                })
                .single();
        if (usedToday >= AccenturyProperties.Learning.ALIAS_REROLL_DAILY_LIMIT) {
            throw new ApiException(ErrorCode.LEARNING_ALIAS_LIMIT_EXCEEDED);
        }
        Timestamp now = Timestamp.from(now());
        for (int i = 0; i < MAX_CANDIDATES; i++) {
            String candidate = LeaderboardAliasWords.random(random);
            if (candidate.equals(current)) {
                continue;
            }
            // 남이 쓰는 후보면 0행이다 - 유일 제약 위반으로 트랜잭션을 깨지 않고 다음 후보로 넘어간다.
            int updated = jdbc.sql("""
                            update leaderboard_alias
                               set alias = :alias, rerolled_on = :today, reroll_count = :count, updated_at = :now
                             where user_id = :userId
                               and not exists (select 1 from leaderboard_alias taken where taken.alias = :alias)
                            """)
                    .param("alias", candidate)
                    .param("today", Date.valueOf(today))
                    .param("count", usedToday + 1)
                    .param("now", now)
                    .param("userId", userId)
                    .update();
            if (updated == 1) {
                log.info("별명 다시 뽑기 userId={}", userId);
                return candidate;
            }
        }
        throw new IllegalStateException("별명 후보가 " + MAX_CANDIDATES + "번 연속 겹쳤다 - 낱말을 늘려야 한다");
    }

    /**
     * 총점은 있는데 별명이 없는 계정에 별명을 만든다 - 전체 대조({@link LearningPointReconciliation})가 부른다. 적립이 별명과
     * 같은 트랜잭션에서 쓰이므로 평소에는 할 일이 없다.
     *
     * @return 이번에 만든 수
     */
    int fillMissing() {
        List<UUID> missing = jdbc.sql("""
                        select t.user_id from learning_point_total t
                         where not exists (select 1 from leaderboard_alias a where a.user_id = t.user_id)
                        """)
                .query(UUID.class)
                .list();
        int filled = 0;
        for (UUID userId : missing) {
            if (ensure(userId).isPresent()) {
                filled++;
            }
        }
        return filled;
    }

    /** 탈퇴 - 이 계정의 별명을 지운다. 탈퇴 트랜잭션 안에서 부른다. 지운 행 수(0 또는 1). */
    int purge(UUID userId) {
        return jdbc.sql("delete from leaderboard_alias where user_id = :userId").param("userId", userId).update();
    }

    /** 탈퇴하지 않은 계정인가. */
    private boolean alive(UUID userId) {
        return jdbc.sql("select count(*) from app_user where id = :userId and deleted_at is null")
                .param("userId", userId)
                .query(Integer.class)
                .single() > 0;
    }

    /** DB 열 정밀도(마이크로초)로 자른 현재 시각. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
