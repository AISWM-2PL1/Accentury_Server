package app.accentury.backend.learning;

import app.accentury.backend.auth.AppUser;
import app.accentury.backend.common.ApiException;
import app.accentury.backend.common.ErrorCode;
import app.accentury.backend.common.RateLimits;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * 전국 순위 (KAN-387, 명세서 §3.23) - 학습 점수 총점({@link LearningPoints})으로 모든 계정을 한 줄로 세운다.
 * <p>
 * <b>순서.</b> 총점이 높은 순, 동점이면 그 총점에 먼저 닿은 순({@code learning_point_total.reached_at}), 그것도 같으면
 * 계정 id 순이다. 그래서 순위 번호가 겹치지 않는다. 점수가 없는 계정은 순위표에 없다.
 * <p>
 * <b>조회할 때마다 그 순간의 값으로 계산한다 (2026-12-30 결정).</b> 캐시와 주기 집계가 없다. 상위 목록과 내 순위와 참여
 * 인원은 REPEATABLE READ 읽기 트랜잭션 하나에서 읽어 같은 스냅샷이다 - 따로 읽으면 그 사이의 적립으로 내 순위와 목록이
 * 어긋난다. 읽기 전에 부른 계정의 적립을 맞춘다({@link LearningPoints#settle}, 구간 요약과 같은 이유) - 세트를 마친 직후
 * 열어도 방금 점수가 순위에 들어 있다.
 * <p>
 * 응답과 로그에 계정을 가리키는 값을 싣지 않는다 - 이름은 서버가 지은 별명뿐이고({@link LeaderboardAliases}), 로그에는
 * 계정 id만 남긴다.
 */
@Service
public class Leaderboard {

    private static final Logger log = LoggerFactory.getLogger(Leaderboard.class);

    /** 순위표에 싣는 줄 수 - 상위 100명. */
    static final int TOP = 100;

    private final LearningPoints points;
    private final LeaderboardAliases aliases;
    private final RateLimits rateLimits;
    private final JdbcClient jdbc;
    /** 순위표의 읽기 - 세 문장이 같은 스냅샷을 본다. */
    private final TransactionTemplate snapshot;

    Leaderboard(LearningPoints points, LeaderboardAliases aliases, RateLimits rateLimits, JdbcClient jdbc,
                PlatformTransactionManager transactionManager) {
        this.points = points;
        this.aliases = aliases;
        this.rateLimits = rateLimits;
        this.jdbc = jdbc;
        this.snapshot = new TransactionTemplate(transactionManager);
        this.snapshot.setReadOnly(true);
        this.snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    /** 순위표 - 상위 100명과 부른 계정의 순위, 참여 인원. */
    LeaderboardResponse view(AppUser user) {
        rateLimits.check(RateLimits.Scope.LEADERBOARD, user.id().toString());
        settle(user.id());
        // 점수가 없는 계정은 여기서 별명이 생긴다. 인증과 지금 사이에 탈퇴했으면 401이다 (§2.1의 계정 확인과 같다).
        String alias = aliases.ensure(user.id()).orElseThrow(() -> new ApiException(ErrorCode.AUTH_TOKEN_INVALID));
        return Objects.requireNonNull(snapshot.execute(tx -> read(user.id(), alias)));
    }

    /** 별명 다시 뽑기 - 순위 조회와 같은 통으로 요청을 센다. */
    LeaderboardAliasResponse rerollAlias(AppUser user) {
        rateLimits.check(RateLimits.Scope.LEADERBOARD, user.id().toString());
        return new LeaderboardAliasResponse(aliases.reroll(user.id()));
    }

    /** 맞추기가 실패해도 순위표는 준다 - 저장된 총점으로 답하고, 다음 조회나 전체 대조가 다시 맞춘다. */
    private void settle(UUID userId) {
        try {
            points.settle(userId);
        } catch (RuntimeException e) {
            log.warn("순위 조회의 학습 점수 대조 실패 - 저장된 총점으로 답한다 userId={} ({})", userId,
                    e.getClass().getSimpleName());
        }
    }

    private LeaderboardResponse read(UUID userId, String myAlias) {
        // 순위 번호는 총점 표의 순서로 매긴다. 별명이 아직 없는 계정(적립과 별명 사이가 어긋난 드문 경우)은 줄에서만 빼고
        // 다른 줄의 번호는 그대로 둔다 - 내 순위와 참여 인원이 총점 표를 세기 때문이다.
        List<Entry> top = jdbc.sql("""
                        select t.user_id, t.total_points, a.alias
                          from (select user_id, total_points, reached_at from learning_point_total
                                 order by total_points desc, reached_at, user_id
                                 limit :top) t
                          left join leaderboard_alias a on a.user_id = t.user_id
                         order by t.total_points desc, t.reached_at, t.user_id
                        """)
                .param("top", TOP)
                .query((rs, rowNum) -> new Entry(rs.getObject("user_id", UUID.class), rs.getInt("total_points"),
                        rs.getString("alias")))
                .list();
        List<LeaderboardResponse.Entry> entries = new ArrayList<>();
        for (int i = 0; i < top.size(); i++) {
            Entry entry = top.get(i);
            if (entry.alias() != null) {
                entries.add(new LeaderboardResponse.Entry(i + 1, entry.alias(), entry.points(),
                        entry.userId().equals(userId)));
            }
        }

        Optional<Integer> myPoints = jdbc.sql("select total_points from learning_point_total where user_id = :userId")
                .param("userId", userId)
                .query(Integer.class)
                .optional();
        // 나보다 앞선 계정 수 + 1이 내 순위다. 조건이 색인(총점 내림차순, 닿은 시각, 계정 id)의 두 구간이다.
        @Nullable Integer myRank = myPoints.isEmpty() ? null : 1 + jdbc.sql("""
                        select count(*)
                          from learning_point_total t, learning_point_total me
                         where me.user_id = :userId
                           and (t.total_points > me.total_points
                                or (t.total_points = me.total_points
                                    and (t.reached_at, t.user_id) < (me.reached_at, me.user_id)))
                        """)
                .param("userId", userId)
                .query(Integer.class)
                .single();
        int participantCount = jdbc.sql("select count(*) from learning_point_total").query(Integer.class).single();
        // 내 별명도 같은 스냅샷에서 읽는다 - 목록의 내 줄과 아래 「나」의 별명이 어긋나지 않는다. 그 사이 사라졌으면
        // (탈퇴) 방금 확인한 값을 준다.
        String alias = aliases.find(userId).orElse(myAlias);
        return new LeaderboardResponse(participantCount, List.copyOf(entries),
                new LeaderboardResponse.Me(myRank, alias, myPoints.orElse(0)));
    }

    /** 총점 표에서 읽은 상위 한 줄 - 계정 id는 「나인가」를 가리는 데만 쓰고 응답에 싣지 않는다. */
    private record Entry(UUID userId, int points, @Nullable String alias) {
    }
}
