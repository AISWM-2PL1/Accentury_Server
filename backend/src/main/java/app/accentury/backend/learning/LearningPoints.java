package app.accentury.backend.learning;

import app.accentury.backend.auth.AppUserRepository;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * 계정의 학습 점수 적립과 총점 (KAN-386, V24 {@code learning_point_*}, 명세서 §3.20 학습 점수).
 * <p>
 * <b>적립은 더하지 않고 시도 기록에서 다시 계산해 맞춘다.</b> {@link #settle}은 계정의 현재 발행본 시도 기록으로 "적립이
 * 어떠해야 하는가"를 다시 계산하고({@link LearningPointPolicy}), 저장된 값에 없거나 저장된 값보다 큰 것만 쓴다. 그래서 같은
 * 완료가 두 번 처리되거나 중간에 실패해 다시 돌려도 결과가 같고, 완료 직후의 적립과 이 기능이 나가기 전 기록의 소급과 누락
 * 복구({@link LearningPointReconciliation})가 한 경로다. 정책 숫자를 올리면 다음 대조가 지난 날짜의 적립도 새 숫자로 올린다
 * (내리지는 않는다).
 * <p>
 * <b>현재 발행본의 기록만 적립한다.</b> 구간 번호가 앱 학습 탭의 구간인 것은 현재 발행본 계열부터이고, 완료 표시와 별도 현재
 * 발행본의 기록만 센다 ({@link LearningProgress}). 발행본이 바뀌어도 이미 받은 적립은 지우지 않는다 - 총점은 누적이다.
 * <p>
 * <b>쓰기는 각 완료 트랜잭션이 커밋된 뒤 따로, 계정 행 잠금으로 시작한다.</b> 완료와 같은 트랜잭션에서 쓰지 않는 이유는
 * {@link LearningAttendance}와 같다 (탈퇴와의 교착). 계정 행 잠금은 둘을 맡는다 - 탈퇴가 먼저면 쓰지 않고(탈퇴는 계정 행을
 * 지우지 않아 FK가 막지 못한다) 쓰기가 먼저면 탈퇴가 {@link LearningRecords#purge}로 지우며, 같은 계정의 두 적립이 겹쳐도
 * 총점을 서로의 적립을 본 뒤에 다시 더한다. 잠금 순서(계정 -> 적립 표)가 탈퇴와 같아 교착이 없다. 시도 기록은 잠금 없이 먼저
 * 읽는다 - 그 사이 다른 적립이 앞서가도 쓰기가 "더 클 때만"이라 값이 내려가지 않고, 총점은 잠금 아래에서 적립 표를 다시 더한다.
 * <p>
 * <b>총점이 생기는 계정에는 순위표 별명도 같은 트랜잭션에서 만든다 (KAN-387).</b> 순위표({@link Leaderboard})는 총점이 있는
 * 계정을 별명으로 보여 주므로, 점수가 있는데 별명이 없는 계정이 생기지 않게 한다 ({@link LeaderboardAliases#ensure}).
 * <p>
 * 로그에는 계정 id와 건수만 남기고 점수는 남기지 않는다.
 */
@Component
public class LearningPoints {

    private static final Logger log = LoggerFactory.getLogger(LearningPoints.class);

    /**
     * 적립을 맞춘 결과.
     *
     * @param totalPoints 맞춘 뒤의 총점 - 탈퇴한 계정이면 0
     * @param changed     이번에 적립을 쓴 것이 있는가
     */
    record Settlement(int totalPoints, boolean changed) {
    }

    private final IntonationLearningRegistry intonationRegistry;
    private final WordLearningRegistry wordRegistry;
    private final IntonationAttemptRepository intonationAttempts;
    private final WordSetAttemptRepository wordAttempts;
    private final AppUserRepository users;
    private final LeaderboardAliases aliases;
    private final JdbcClient jdbc;
    private final TransactionTemplate transactionTemplate;

    LearningPoints(IntonationLearningRegistry intonationRegistry, WordLearningRegistry wordRegistry,
                   IntonationAttemptRepository intonationAttempts, WordSetAttemptRepository wordAttempts,
                   AppUserRepository users, LeaderboardAliases aliases, JdbcClient jdbc,
                   TransactionTemplate transactionTemplate) {
        this.intonationRegistry = intonationRegistry;
        this.wordRegistry = wordRegistry;
        this.intonationAttempts = intonationAttempts;
        this.wordAttempts = wordAttempts;
        this.users = users;
        this.aliases = aliases;
        this.jdbc = jdbc;
        this.transactionTemplate = transactionTemplate;
    }

    /**
     * 이 계정의 적립을 시도 기록에 맞추고 총점을 돌려준다. 트랜잭션 밖에서 부른다 - 빠진 적립이 있으면 자기 트랜잭션을 열어
     * 쓴다. 빠진 것이 없으면 읽기만 한다.
     *
     * @return 맞춘 뒤의 총점 - 탈퇴한 계정이면 0
     */
    public int settle(UUID userId) {
        return reconcile(userId).totalPoints();
    }

    /** {@link #settle}과 같되 이번에 쓴 것이 있는지도 알려 준다 - 전체 대조가 맞춘 계정을 센다. */
    Settlement reconcile(UUID userId) {
        Expected expected = expected(userId);
        Stored stored = stored(userId, expected.contentVersions());
        List<LearningPointPolicy.Grant> grants = expected.grants().stream()
                .filter(grant -> stored.pointsOf(grant) < grant.points())
                .toList();
        List<LearningPointPolicy.Bonus> bonuses = expected.bonuses().stream()
                .filter(bonus -> !stored.bonusLevels().contains(bonus.level()))
                .toList();
        if (grants.isEmpty() && bonuses.isEmpty()) {
            return new Settlement(stored.totalPoints(), false);
        }
        Integer total = transactionTemplate.execute(tx -> {
            // 첫 잠금 - 탈퇴와 이 계정의 다른 적립을 줄 세운다 (클래스 javadoc).
            if (users.lockActive(userId).isEmpty()) {
                return null;
            }
            grants.forEach(grant -> upsert(userId, grant));
            bonuses.forEach(bonus -> insert(userId, bonus));
            int refreshed = refreshTotal(userId);
            // 총점이 생겼으니 순위표에 보일 별명도 있어야 한다 - 이미 있으면 그대로 둔다 (KAN-387). 후보가 계속 겹쳐 짓지
            // 못해도 적립은 커밋한다 - 점수가 별명 때문에 막히면 안 되고, 별명은 전체 대조나 순위 조회가 다시 만든다.
            try {
                aliases.ensure(userId);
            } catch (IllegalStateException e) {
                log.warn("순위표 별명을 만들지 못했다 - 전체 대조가 다시 만든다 userId={}", userId);
            }
            return refreshed;
        });
        if (total == null) {
            return new Settlement(0, false);
        }
        log.info("학습 점수 적립 userId={} 세트 적립 {}건, 완주 보너스 {}건", userId, grants.size(), bonuses.size());
        return new Settlement(total, true);
    }

    /** 저장된 총점 - 적립이 없는 계정은 0이다. 읽기만 한다. */
    public int total(UUID userId) {
        return jdbc.sql("select total_points from learning_point_total where user_id = :userId")
                .param("userId", userId)
                .query(Integer.class)
                .optional()
                .orElse(0);
    }

    /**
     * 현재 발행본에 완료 기록이 있는 계정 - 전체 대조({@link LearningPointReconciliation})가 훑는다. 완료 기록이 없는 계정은
     * 적립할 것이 없다.
     */
    List<UUID> learners() {
        return jdbc.sql("""
                        select user_id from intonation_learning_attempt
                         where content_version = :intonationVersion and status = 'COMPLETED'
                        union
                        select user_id from word_set_attempt
                         where content_version = :wordVersion and completed_at is not null
                        """)
                .param("intonationVersion", intonationRegistry.current().definition().contentVersion())
                .param("wordVersion", wordRegistry.current().definition().contentVersion())
                .query(UUID.class)
                .list();
    }

    /** 탈퇴 - 이 계정의 적립 기록과 총점을 전부 지운다. 탈퇴 트랜잭션 안에서 부른다. 지운 행 수. */
    int purge(UUID userId) {
        int deleted = 0;
        for (String table : List.of("learning_point_grant", "learning_point_level_bonus", "learning_point_total")) {
            deleted += jdbc.sql("delete from " + table + " where user_id = :userId").param("userId", userId).update();
        }
        return deleted;
    }

    /** 시도 기록이 말하는 적립 - 현재 발행본 둘의 세트 적립과 구간 완주 보너스. */
    private record Expected(Set<String> contentVersions, List<LearningPointPolicy.Grant> grants,
                            List<LearningPointPolicy.Bonus> bonuses) {
    }

    private Expected expected(UUID userId) {
        IntonationLearningDefinition intonation = intonationRegistry.current().definition();
        WordLearningDefinition word = wordRegistry.current().definition();
        List<LearningPointPolicy.Grant> grants = new ArrayList<>();
        // 구간마다 그 구간 세트들의 첫 완료 시각 - 완료한 적이 없는 세트는 null로 자리를 채운다.
        Map<Integer, List<@Nullable Instant>> firstCompletions = new TreeMap<>();

        Map<String, List<LearningPointPolicy.CardCompletion>> byCard = new HashMap<>();
        for (IntonationAttemptRepository.CardScore row : intonationAttempts.findCompletedCardScores(userId,
                intonation.contentVersion())) {
            Instant finishedAt = row.getFinishedAt();
            if (finishedAt != null) {
                byCard.computeIfAbsent(row.getCardId(), cardId -> new ArrayList<>())
                        .add(new LearningPointPolicy.CardCompletion(row.getCardId(), row.getScore(), finishedAt));
            }
        }
        for (IntonationLearningDefinition.Course course : intonation.courses()) {
            List<String> cardIds = course.cards().stream().map(IntonationLearningDefinition.Card::cardId).toList();
            List<LearningPointPolicy.CardCompletion> completions = cardIds.stream()
                    .flatMap(cardId -> byCard.getOrDefault(cardId, List.of()).stream())
                    .toList();
            LearningPointPolicy.SetLedger ledger = LearningPointPolicy.intonationCourse(intonation.contentVersion(),
                    course.courseId(), course.level(), cardIds, completions);
            grants.addAll(ledger.grants());
            firstCompletions.computeIfAbsent(course.level(), level -> new ArrayList<>()).add(ledger.firstCompletedAt());
        }

        Map<String, List<LearningPointPolicy.WordCompletion>> bySet = new HashMap<>();
        for (WordSetAttempt attempt : wordAttempts.findCompletedNewestFirst(userId, word.contentVersion())) {
            int accuracy = WordAttemptResultResponse.accuracyPercent(
                    Objects.requireNonNull(attempt.correctCount(), "완료된 시도의 정답 수가 없다"), attempt.itemCount());
            bySet.computeIfAbsent(attempt.setId(), setId -> new ArrayList<>())
                    .add(new LearningPointPolicy.WordCompletion(accuracy,
                            Objects.requireNonNull(attempt.completedAt(), "완료된 시도의 완료 시각이 없다")));
        }
        for (WordLearningDefinition.Set set : word.sets()) {
            LearningPointPolicy.SetLedger ledger = LearningPointPolicy.wordSet(word.contentVersion(), set.setId(),
                    set.level(), bySet.getOrDefault(set.setId(), List.of()));
            grants.addAll(ledger.grants());
            firstCompletions.computeIfAbsent(set.level(), level -> new ArrayList<>()).add(ledger.firstCompletedAt());
        }

        List<LearningPointPolicy.Bonus> bonuses = new ArrayList<>();
        firstCompletions.forEach((level, completions) ->
                LearningPointPolicy.levelBonus(level, completions).ifPresent(bonuses::add));
        // Set.of는 두 버전 문자열이 같으면 던진다 - 두 발행본 표가 같은 이름을 쓰지 못하게 막는 제약은 없다.
        Set<String> contentVersions = new HashSet<>(List.of(intonation.contentVersion(), word.contentVersion()));
        return new Expected(contentVersions, grants, bonuses);
    }

    /** 세트 적립 한 행의 키. */
    private record GrantKey(String contentVersion, String setId, LocalDate earnedOn) {
    }

    /** 지금 저장된 적립 - 대조할 발행본의 세트 적립 점수, 보너스를 받은 구간, 총점. */
    private record Stored(Map<GrantKey, Integer> grantPoints, Set<Integer> bonusLevels, int totalPoints) {

        /** 이 적립 자리에 저장된 점수 - 아직 없으면 0이다. */
        private int pointsOf(LearningPointPolicy.Grant grant) {
            return grantPoints.getOrDefault(
                    new GrantKey(grant.contentVersion(), grant.setId(), grant.earnedOn()), 0);
        }
    }

    private Stored stored(UUID userId, Set<String> contentVersions) {
        Map<GrantKey, Integer> grantPoints = new HashMap<>();
        jdbc.sql("""
                        select content_version, set_id, earned_on, points from learning_point_grant
                         where user_id = :userId and content_version in (:contentVersions)
                        """)
                .param("userId", userId)
                .param("contentVersions", contentVersions)
                .query((rs, rowNum) -> Map.entry(new GrantKey(rs.getString("content_version"),
                        rs.getString("set_id"), rs.getDate("earned_on").toLocalDate()), rs.getInt("points")))
                .list()
                .forEach(row -> grantPoints.put(row.getKey(), row.getValue()));
        Set<Integer> bonusLevels = new HashSet<>(
                jdbc.sql("select level from learning_point_level_bonus where user_id = :userId")
                        .param("userId", userId)
                        .query(Integer.class)
                        .list());
        return new Stored(grantPoints, bonusLevels, total(userId));
    }

    /** 그날 적립을 넣거나, 이미 있으면 더 클 때만 올린다 - 같은 날 별이 늘면 오르고 줄어든 재도전은 바꾸지 않는다. */
    private void upsert(UUID userId, LearningPointPolicy.Grant grant) {
        jdbc.sql("""
                        insert into learning_point_grant
                            (user_id, content_version, set_id, earned_on, level, stars, points, earned_at)
                        values (:userId, :contentVersion, :setId, :earnedOn, :level, :stars, :points, :earnedAt)
                        on conflict (user_id, content_version, set_id, earned_on) do update
                            set level = excluded.level,
                                stars = excluded.stars,
                                points = excluded.points,
                                earned_at = excluded.earned_at
                            where learning_point_grant.points < excluded.points
                        """)
                .param("userId", userId)
                .param("contentVersion", grant.contentVersion())
                .param("setId", grant.setId())
                .param("earnedOn", Date.valueOf(grant.earnedOn()))
                .param("level", grant.level())
                .param("stars", grant.stars())
                .param("points", grant.points())
                .param("earnedAt", Timestamp.from(grant.earnedAt()))
                .update();
    }

    /** 완주 보너스는 계정과 구간마다 한 번이다 - 이미 있으면 두고, 발행본이 바뀌어도 다시 주지 않는다. */
    private void insert(UUID userId, LearningPointPolicy.Bonus bonus) {
        jdbc.sql("""
                        insert into learning_point_level_bonus (user_id, level, points, earned_at)
                        values (:userId, :level, :points, :earnedAt)
                        on conflict (user_id, level) do nothing
                        """)
                .param("userId", userId)
                .param("level", bonus.level())
                .param("points", bonus.points())
                .param("earnedAt", Timestamp.from(bonus.earnedAt()))
                .update();
    }

    /**
     * 총점을 두 적립 표에서 다시 더해 쓴다 - 그래서 총점은 늘 적립 기록의 합이다. 닿은 시각은 가장 늦은 적립의 시각이다.
     * 계정 행 잠금 아래에서 부르므로 겹친 적립의 커밋된 행도 이 합에 들어온다.
     *
     * @return 다시 더한 총점 - 적립이 하나도 없으면 0
     */
    private int refreshTotal(UUID userId) {
        return jdbc.sql("""
                        insert into learning_point_total (user_id, total_points, reached_at)
                        select :userId, sum(points), max(earned_at)
                          from (select points, earned_at from learning_point_grant where user_id = :userId
                                union all
                                select points, earned_at from learning_point_level_bonus where user_id = :userId) earned
                        having sum(points) > 0
                        on conflict (user_id) do update
                            set total_points = excluded.total_points, reached_at = excluded.reached_at
                        returning total_points
                        """)
                .param("userId", userId)
                .query(Integer.class)
                .optional()
                .orElse(0);
    }
}
