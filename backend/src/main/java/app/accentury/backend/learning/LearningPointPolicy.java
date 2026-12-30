package app.accentury.backend.learning;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 학습 점수 정책 (KAN-386, 명세서 §3.20 학습 점수) - 숫자와 규칙은 여기에만 둔다.
 * <p>
 * 학습 점수는 전국 순위(KAN-387)에 쓰는 누적 점수다. 별을 정하는 세트 점수(0~100, {@link LearningStars})와 다른 값이고
 * 초기화하지 않는다. 두 가지로 쌓인다 (2026-12-30 결정).
 * <ul>
 *   <li><b>세트 적립</b> - 세트(억양 코스 또는 단어 세트)를 마치면 구간 번호 x 10 x 별 수. 같은 세트는 하루(KST)에 한 번만
 *       센다. 같은 날 다시 마쳐 별이 늘면 그날 적립이 오르고, 줄어든 재도전은 바꾸지 않는다. 별은 {@link LearningStars}의
 *       경계를 그대로 쓰되 최고 기록이 아니라 그날의 기록으로 낸다.</li>
 *   <li><b>구간 완주 보너스</b> - 구간의 세트를 모두 완료하면 구간 번호 x 100을 한 번.</li>
 * </ul>
 * 여기는 DB를 모른다. 계정의 시도 기록을 받아 "그 기록이면 적립이 어떠해야 하는가"를 돌려줄 뿐이고, 저장된 적립을 그 값에
 * 맞추는 일은 {@link LearningPoints}가 한다. 같은 기록에는 늘 같은 답이라 적립, 소급, 누락 복구가 한 계산을 쓴다.
 * <p>
 * 날짜 경계는 출석과 같은 Asia/Seoul 자정이다 ({@link LearningAttendance#attendanceDate}).
 */
final class LearningPointPolicy {

    /** 세트 적립에서 구간 번호와 별 수에 곱하는 수 - 구간 1의 별 1개가 10점, 구간 5의 별 3개가 150점이다. */
    private static final int POINTS_PER_LEVEL_STAR = 10;

    /** 완주 보너스에서 구간 번호에 곱하는 수 - 구간 1이 100점, 구간 5가 500점이다. */
    private static final int BONUS_PER_LEVEL = 100;

    private LearningPointPolicy() {
    }

    /** 세트 하나의 하루 적립 - 구간 번호 x 10 x 별 수. */
    static int setPoints(int level, int stars) {
        return level * POINTS_PER_LEVEL_STAR * stars;
    }

    /** 구간 완주 보너스 - 구간 번호 x 100. */
    static int levelBonusPoints(int level) {
        return level * BONUS_PER_LEVEL;
    }

    /**
     * 세트 하나의 하루 적립.
     *
     * @param setId    억양은 코스 id, 단어는 세트 id
     * @param earnedOn 적립 날짜 (KST)
     * @param stars    그날 받은 별 (1~3)
     * @param earnedAt 그날 이 별에 처음 닿은 완료의 시각 - 같은 날 별이 늘었으면 늘어난 때다
     */
    record Grant(String contentVersion, String setId, LocalDate earnedOn, int level, int stars, int points,
                 Instant earnedAt) {
    }

    /**
     * 구간 완주 보너스.
     *
     * @param earnedAt 구간의 마지막 세트가 처음 완료된 시각
     */
    record Bonus(int level, int points, Instant earnedAt) {
    }

    /**
     * 세트 하나의 기록에서 나온 것.
     *
     * @param grants           적립한 날마다 하나 - 날짜 오름차순
     * @param firstCompletedAt 세트가 처음 완료된 시각 (목록의 {@code completed}가 참이 된 때) - 완료한 적이 없으면 null.
     *                         완주 보너스의 재료다
     */
    record SetLedger(List<Grant> grants, @Nullable Instant firstCompletedAt) {
    }

    /** 완료한 단어 시도 하나 - 정답률(0~100)과 완료 시각. */
    record WordCompletion(int accuracyPercent, Instant completedAt) {
    }

    /**
     * 채점을 {@code COMPLETED}로 마친 억양 시도 하나.
     *
     * @param score 변환 점수 (0~100) - 채점 완료가 늘 채우지만 열이 null을 허용한다. null이면 카드 완료로는 세고 별에는 쓰지 못한다
     */
    record CardCompletion(String cardId, @Nullable Integer score, Instant finishedAt) {
    }

    /**
     * 단어 세트 하나 - 완료한 시도가 있는 날마다 적립하고, 별은 그날 완료한 시도의 정답률 가운데 가장 높은 값으로 낸다.
     *
     * @param completions 이 세트의 완료한 시도 - 순서는 상관없다
     */
    static SetLedger wordSet(String contentVersion, String setId, int level, Collection<WordCompletion> completions) {
        List<WordCompletion> ordered = completions.stream()
                .sorted(Comparator.comparing(WordCompletion::completedAt))
                .toList();
        DayGrants days = new DayGrants(contentVersion, setId, level);
        for (WordCompletion completion : ordered) {
            days.offer(completion.completedAt(), LearningStars.stars(completion.accuracyPercent()));
        }
        return new SetLedger(days.finish(), ordered.isEmpty() ? null : ordered.getFirst().completedAt());
    }

    /**
     * 억양 코스 하나. 억양에는 세트 단위 시도가 없고 카드마다 따로 채점하므로 하루를 이렇게 본다.
     * <ul>
     *   <li><b>그날 모든 카드를 채점까지 마친 날</b>에 적립한다. 별은 그날 카드별 최고 점수의 평균이다 (세트 점수와 같은
     *       반올림, {@link LearningStars#intonationSetScore}).</li>
     *   <li><b>코스가 처음 완료된 날</b>은 카드가 그날 것이 아니어도 적립한다 - 카드를 여러 날에 나눠 마쳤으면 마지막 카드를
     *       마친 날이다. 별은 그날까지의 카드별 최고 점수로 낸다 (목록의 세트 점수와 같은 값).</li>
     * </ul>
     * 시도를 끝난 순서대로 훑으며 그 시점의 별을 다시 내고, 그날 가장 높았던 별과 그 별에 처음 닿은 시각을 남긴다.
     *
     * @param cardIds     코스의 카드 전부
     * @param completions 이 코스 카드의 채점 완료 시도 - 순서는 상관없다. 다른 코스의 카드는 넣지 않는다
     */
    static SetLedger intonationCourse(String contentVersion, String courseId, int level, Collection<String> cardIds,
                                      Collection<CardCompletion> completions) {
        List<CardCompletion> ordered = completions.stream()
                .sorted(Comparator.comparing(CardCompletion::finishedAt).thenComparing(CardCompletion::cardId))
                .toList();
        DayGrants days = new DayGrants(contentVersion, courseId, level);
        Map<String, Integer> bestEver = new HashMap<>();
        Map<String, Integer> bestToday = new HashMap<>();
        Set<String> done = new HashSet<>();
        @Nullable LocalDate today = null;
        @Nullable Instant firstCompletedAt = null;
        for (CardCompletion completion : ordered) {
            LocalDate day = LearningAttendance.attendanceDate(completion.finishedAt());
            if (!day.equals(today)) {
                today = day;
                bestToday.clear();
            }
            done.add(completion.cardId());
            Integer score = completion.score();
            if (score != null) {
                bestEver.merge(completion.cardId(), score, Math::max);
                bestToday.merge(completion.cardId(), score, Math::max);
            }
            if (firstCompletedAt == null && !cardIds.isEmpty() && done.containsAll(cardIds)) {
                firstCompletedAt = completion.finishedAt();
            }
            // 그날 채점하지 않은 카드가 하나라도 있으면 세트 점수가 null이라 별이 0이다 - 카드 한 장만 다시 녹음한 날은
            // 적립이 없다 (LearningStars.intonationSetScore는 모든 카드의 점수가 있을 때만 값을 낸다).
            int stars = LearningStars.stars(LearningStars.intonationSetScore(cardIds, bestToday));
            // 코스가 처음 완료된 날만 지금까지의 최고 점수로도 본다 - 그날의 카드가 모자라도 적립한다.
            if (firstCompletedAt != null && day.equals(LearningAttendance.attendanceDate(firstCompletedAt))) {
                stars = Math.max(stars, LearningStars.stars(LearningStars.intonationSetScore(cardIds, bestEver)));
            }
            days.offer(completion.finishedAt(), stars);
        }
        return new SetLedger(days.finish(), firstCompletedAt);
    }

    /**
     * 구간 완주 보너스 - 구간의 세트가 모두 완료됐을 때만 있다. 시각은 마지막 세트가 처음 완료된 때다.
     *
     * @param firstCompletions 이 구간의 모든 세트(억양 코스와 단어 세트)의 {@link SetLedger#firstCompletedAt()} - 완료한 적이
     *                         없는 세트는 null
     */
    static Optional<Bonus> levelBonus(int level, Collection<@Nullable Instant> firstCompletions) {
        if (firstCompletions.isEmpty()) {
            return Optional.empty();
        }
        Instant last = Instant.MIN;
        for (Instant completedAt : firstCompletions) {
            if (completedAt == null) {
                return Optional.empty();
            }
            if (completedAt.isAfter(last)) {
                last = completedAt;
            }
        }
        return Optional.of(new Bonus(level, levelBonusPoints(level), last));
    }

    /**
     * 세트 하나의 날짜별 적립을 모은다. 시각 순으로 "이 시각에 그날 별이 몇 개였나"를 받아, 날마다 가장 높았던 별과 그 별에
     * 처음 닿은 시각을 남긴다 - 같은 날 별이 늘면 오르고 줄어든 재도전은 무시된다. 별이 0인 날(아직 세트를 마치지 못한
     * 날)은 적립이 없다.
     */
    private static final class DayGrants {

        private final String contentVersion;
        private final String setId;
        private final int level;
        private final List<Grant> grants = new ArrayList<>();
        private @Nullable LocalDate day;
        private int stars;
        private Instant earnedAt = Instant.MIN;

        private DayGrants(String contentVersion, String setId, int level) {
            this.contentVersion = contentVersion;
            this.setId = setId;
            this.level = level;
        }

        /** 시각 오름차순으로 부른다. */
        private void offer(Instant at, int starsNow) {
            LocalDate date = LearningAttendance.attendanceDate(at);
            if (!date.equals(day)) {
                flush();
                day = date;
                stars = 0;
            }
            if (starsNow > stars) {
                stars = starsNow;
                earnedAt = at;
            }
        }

        private List<Grant> finish() {
            flush();
            return List.copyOf(grants);
        }

        private void flush() {
            if (day != null && stars > 0) {
                grants.add(new Grant(contentVersion, setId, day, level, stars, setPoints(level, stars), earnedAt));
            }
        }
    }
}
