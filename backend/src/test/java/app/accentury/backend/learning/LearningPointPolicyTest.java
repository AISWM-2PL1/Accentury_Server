package app.accentury.backend.learning;

import app.accentury.backend.learning.LearningPointPolicy.Bonus;
import app.accentury.backend.learning.LearningPointPolicy.CardCompletion;
import app.accentury.backend.learning.LearningPointPolicy.Grant;
import app.accentury.backend.learning.LearningPointPolicy.SetLedger;
import app.accentury.backend.learning.LearningPointPolicy.WordCompletion;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 학습 점수 정책 (KAN-386, 명세서 §3.20 학습 점수) - DB 없이 숫자와 규칙만 고정한다. 시도 기록에서 적립 표까지 가는 길은
 * {@code LearningPointsApiTest}가 본다.
 */
class LearningPointPolicyTest {

    private static final String VERSION = "in-test.1";
    private static final String SET = "set-1";
    private static final List<String> CARDS = List.of("c1", "c2", "c3");

    // === 점수표 (AC 1) ===

    @Test
    void 세트_적립은_구간_번호에_10과_별_수를_곱한다() {
        int[][] table = {
                {10, 20, 30},
                {20, 40, 60},
                {30, 60, 90},
                {40, 80, 120},
                {50, 100, 150},
        };
        for (int level = 1; level <= 5; level++) {
            for (int stars = 1; stars <= 3; stars++) {
                assertEquals(table[level - 1][stars - 1], LearningPointPolicy.setPoints(level, stars),
                        "구간 " + level + " 별 " + stars);
            }
        }
    }

    @Test
    void 완주_보너스는_구간_번호에_100을_곱한다() {
        assertEquals(100, LearningPointPolicy.levelBonusPoints(1));
        assertEquals(200, LearningPointPolicy.levelBonusPoints(2));
        assertEquals(300, LearningPointPolicy.levelBonusPoints(3));
        assertEquals(400, LearningPointPolicy.levelBonusPoints(4));
        assertEquals(500, LearningPointPolicy.levelBonusPoints(5));
    }

    // === 단어 세트의 하루 (AC 2, AC 3) ===

    @Test
    void 단어_세트는_같은_날_여러_번_마쳐도_하루에_한_번만_적립한다() {
        SetLedger ledger = LearningPointPolicy.wordSet(VERSION, SET, 2, List.of(
                new WordCompletion(33, kst(1, 10, 0)),
                new WordCompletion(33, kst(1, 11, 0)),
                new WordCompletion(33, kst(1, 23, 0))));

        // 정답률 33은 별 2개다 - 구간 2 x 10 x 2 = 40.
        assertEquals(List.of(new Grant(VERSION, SET, day(1), 2, 2, 40, kst(1, 10, 0))), ledger.grants());
        assertEquals(kst(1, 10, 0), ledger.firstCompletedAt());
    }

    @Test
    void 단어_세트는_KST_자정이_지나면_다시_적립한다() {
        // KST 23:59와 다음 날 00:01은 UTC 날짜가 같아도 적립 날짜가 다르다.
        Instant beforeMidnight = Instant.parse("2026-12-01T14:59:00Z");
        Instant afterMidnight = Instant.parse("2026-12-01T15:01:00Z");
        // 넣는 순서는 상관없다.
        SetLedger ledger = LearningPointPolicy.wordSet(VERSION, SET, 1, List.of(
                new WordCompletion(100, afterMidnight),
                new WordCompletion(100, beforeMidnight)));

        assertEquals(List.of(
                new Grant(VERSION, SET, day(1), 1, 3, 30, beforeMidnight),
                new Grant(VERSION, SET, day(2), 1, 3, 30, afterMidnight)), ledger.grants());
        assertEquals(beforeMidnight, ledger.firstCompletedAt());
    }

    @Test
    void 같은_날_별이_늘면_적립이_오르고_줄어든_재도전은_바꾸지_않는다() {
        SetLedger ledger = LearningPointPolicy.wordSet(VERSION, SET, 5, List.of(
                new WordCompletion(0, kst(1, 10, 0)),      // 별 1개
                new WordCompletion(100, kst(1, 11, 0)),    // 별 3개로 오른다
                new WordCompletion(33, kst(1, 12, 0)),     // 별 2개 - 줄어든 재도전
                new WordCompletion(100, kst(1, 13, 0))));  // 다시 별 3개 - 이미 닿았다

        // 그날 가장 높은 별 기준이고, 시각은 그 별에 처음 닿은 때다.
        assertEquals(List.of(new Grant(VERSION, SET, day(1), 5, 3, 150, kst(1, 11, 0))), ledger.grants());
    }

    @Test
    void 완료한_시도가_없는_단어_세트는_적립도_첫_완료도_없다() {
        SetLedger ledger = LearningPointPolicy.wordSet(VERSION, SET, 1, List.of());
        assertEquals(List.of(), ledger.grants());
        assertNull(ledger.firstCompletedAt());
    }

    // === 억양 코스의 하루 (AC 4) ===

    @Test
    void 억양_코스는_그날_모든_카드를_채점해야_적립한다() {
        List<CardCompletion> two = List.of(card("c1", 80, kst(1, 10, 0)), card("c2", 80, kst(1, 10, 5)));
        SetLedger partial = LearningPointPolicy.intonationCourse(VERSION, SET, 1, CARDS, two);
        assertEquals(List.of(), partial.grants());
        assertNull(partial.firstCompletedAt());

        List<CardCompletion> three = new ArrayList<>(two);
        three.add(card("c3", 80, kst(1, 10, 10)));
        SetLedger complete = LearningPointPolicy.intonationCourse(VERSION, SET, 1, CARDS, three);
        // 평균 80은 별 3개다 - 구간 1 x 10 x 3 = 30. 시각은 마지막 카드가 채점된 때다.
        assertEquals(List.of(new Grant(VERSION, SET, day(1), 1, 3, 30, kst(1, 10, 10))), complete.grants());
        assertEquals(kst(1, 10, 10), complete.firstCompletedAt());
    }

    @Test
    void 억양_코스의_별은_최고_기록이_아니라_그날_카드별_최고_점수의_평균이다() {
        SetLedger ledger = LearningPointPolicy.intonationCourse(VERSION, SET, 3, CARDS, List.of(
                card("c1", 90, kst(1, 10, 0)), card("c2", 90, kst(1, 10, 5)), card("c3", 90, kst(1, 10, 10)),
                // 다음 날은 전부 20점이다 - 전날의 90점을 끌어오지 않는다. 같은 카드를 두 번 하면 그날의 높은 쪽이다.
                card("c1", 10, kst(2, 9, 0)), card("c1", 20, kst(2, 9, 5)), card("c2", 20, kst(2, 9, 10)),
                card("c3", 20, kst(2, 9, 15))));

        assertEquals(List.of(
                new Grant(VERSION, SET, day(1), 3, 3, 90, kst(1, 10, 10)),
                new Grant(VERSION, SET, day(2), 3, 1, 30, kst(2, 9, 15))), ledger.grants());
    }

    @Test
    void 억양_코스도_같은_날_다시_녹음해_별이_늘면_적립이_오른다() {
        SetLedger ledger = LearningPointPolicy.intonationCourse(VERSION, SET, 2, CARDS, List.of(
                card("c1", 20, kst(1, 10, 0)), card("c2", 20, kst(1, 10, 5)), card("c3", 20, kst(1, 10, 10)),
                // 카드 하나만 다시 녹음해도 그날 평균이 오른다 - (100 + 20 + 20) / 3 = 46.67 → 47, 별 2개.
                card("c1", 100, kst(1, 11, 0)),
                // 점수가 내려간 재녹음은 그날 최고를 바꾸지 않는다.
                card("c2", 0, kst(1, 12, 0))));

        assertEquals(List.of(new Grant(VERSION, SET, day(1), 2, 2, 40, kst(1, 11, 0))), ledger.grants());
    }

    @Test
    void 억양_코스를_여러_날에_나눠_마치면_마지막_카드를_마친_날에_지금까지의_최고_점수로_적립한다() {
        List<CardCompletion> spread = new ArrayList<>(List.of(
                card("c1", 80, kst(1, 10, 0)),
                card("c2", 80, kst(2, 10, 0)),
                card("c3", 10, kst(3, 10, 0))));
        SetLedger ledger = LearningPointPolicy.intonationCourse(VERSION, SET, 4, CARDS, spread);

        // 1일과 2일에는 코스가 완료되지 않았다. 3일에 완료되고 별은 (80 + 80 + 10) / 3 = 56.67 → 57, 2개다.
        assertEquals(List.of(new Grant(VERSION, SET, day(3), 4, 2, 80, kst(3, 10, 0))), ledger.grants());
        assertEquals(kst(3, 10, 0), ledger.firstCompletedAt());

        // 같은 날 마지막 카드를 다시 녹음해 최고 점수가 오르면 그날 적립도 오른다 - 평균 80, 별 3개.
        spread.add(card("c3", 80, kst(3, 11, 0)));
        ledger = LearningPointPolicy.intonationCourse(VERSION, SET, 4, CARDS, spread);
        assertEquals(List.of(new Grant(VERSION, SET, day(3), 4, 3, 120, kst(3, 11, 0))), ledger.grants());
        assertEquals(kst(3, 10, 0), ledger.firstCompletedAt(), "첫 완료 시각은 그대로다");
    }

    @Test
    void 억양_코스의_첫_완료_뒤로는_그날_모든_카드를_다시_채점한_날만_적립한다() {
        SetLedger ledger = LearningPointPolicy.intonationCourse(VERSION, SET, 1, CARDS, List.of(
                card("c1", 80, kst(1, 10, 0)), card("c2", 80, kst(1, 10, 5)), card("c3", 80, kst(1, 10, 10)),
                // 5일에는 카드 하나만 다시 녹음했다 - 최고 기록은 오르지만 그날 적립은 없다.
                card("c1", 100, kst(5, 10, 0)),
                // 6일에는 세 장을 다 했다.
                card("c1", 40, kst(6, 10, 0)), card("c2", 40, kst(6, 10, 5)), card("c3", 40, kst(6, 10, 10))));

        assertEquals(List.of(
                new Grant(VERSION, SET, day(1), 1, 3, 30, kst(1, 10, 10)),
                new Grant(VERSION, SET, day(6), 1, 2, 20, kst(6, 10, 10))), ledger.grants());
    }

    @Test
    void 점수가_없는_채점_완료는_카드_완료로는_세고_별에는_쓰지_않는다() {
        SetLedger ledger = LearningPointPolicy.intonationCourse(VERSION, SET, 1, CARDS, List.of(
                card("c1", null, kst(1, 10, 0)), card("c2", 80, kst(1, 10, 5)), card("c3", 80, kst(1, 10, 10))));

        assertEquals(List.of(), ledger.grants());
        assertEquals(kst(1, 10, 10), ledger.firstCompletedAt(), "목록의 완료 표시와 같이 점수와 무관하게 완료다");
    }

    // === 구간 완주 보너스 (AC 5) ===

    @Test
    void 완주_보너스는_구간의_세트가_모두_완료됐을_때만_있고_시각은_마지막_세트의_첫_완료다() {
        assertEquals(Optional.of(new Bonus(3, 300, kst(4, 9, 0))),
                LearningPointPolicy.levelBonus(3, List.of(kst(1, 9, 0), kst(4, 9, 0), kst(2, 9, 0))));
        // 하나라도 완료하지 않았으면 없다.
        assertTrue(LearningPointPolicy.levelBonus(3, Arrays.asList(kst(1, 9, 0), null, kst(2, 9, 0))).isEmpty());
        // 세트가 없는 구간에는 완주가 없다.
        assertTrue(LearningPointPolicy.levelBonus(3, List.of()).isEmpty());
    }

    // === 도우미 ===

    private static CardCompletion card(String cardId, Integer score, Instant finishedAt) {
        return new CardCompletion(cardId, score, finishedAt);
    }

    /** 2026년 12월 {@code dayOfMonth}일의 KST 시각. */
    private static Instant kst(int dayOfMonth, int hour, int minute) {
        return LocalDateTime.of(2026, 12, dayOfMonth, hour, minute).atZone(LearningAttendance.ZONE).toInstant();
    }

    private static LocalDate day(int dayOfMonth) {
        return LocalDate.of(2026, 12, dayOfMonth);
    }
}
