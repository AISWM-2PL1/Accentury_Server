package app.accentury.backend.learning;

import app.accentury.backend.IntegrationTest;
import app.accentury.backend.analysis.AiAnalysisClient;
import app.accentury.backend.common.AccenturyProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 학습 점수의 실행 가능한 명세 (KAN-386, 명세서 §3.20 학습 점수) - 실제 PostgreSQL 위에서 가짜 IdP로 돈다. 숫자와 날짜 규칙
 * 자체는 {@code LearningPointPolicyTest}가 DB 없이 고정하고, 여기서는 시도 기록에서 적립 표와 구간 요약의 총점까지 가는 길을 본다.
 * <p>
 * 날짜가 걸린 규칙은 고정된 지난 시각의 시도를 표에 직접 심어 본다 - 적립은 지금 시각과 무관하게 시도 기록의 시각만으로
 * 정해진다. 표에 심은 시도는 완료 지점을 거치지 않으므로 적립은 구간 요약 조회나 전체 대조가 맞춘다. 완료 지점의 적립은 실제
 * 완료 API와 채점 원장({@link IntonationAttemptLedger})을 거쳐 본다.
 * <p>
 * 전체 대조는 기동 3분 뒤 스스로도 돈다. 그래서 "아직 적립되지 않았다"는 적립을 막아 둔 동안에만 단언한다.
 * <p>
 * 세트와 코스는 발행본에서 읽는다 ({@code LearningProgressApiTest}와 같은 이유). 점수 숫자는 지금 발행본의 모양(구간마다 억양
 * 5코스와 단어 4세트, 코스와 세트마다 3장)을 전제로 적었고, 그 전제는 테스트가 먼저 확인한다.
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = "accentury.auth.fake-idp=true")
class LearningPointsApiTest extends IntegrationTest {

    private static final String POLICY_VERSION = AccenturyProperties.Auth.PRIVACY_POLICY_VERSION;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private IntonationLearningRegistry intonationRegistry;

    @Autowired
    private WordLearningRegistry wordRegistry;

    @Autowired
    private IntonationAttemptLedger ledger;

    @Autowired
    private LearningPoints points;

    @Autowired
    private LearningPointReconciliation reconciliation;

    @Autowired
    private JdbcTemplate jdbc;

    // === 세트 적립 - 단어 (AC 2, AC 3) ===

    @Test
    void 단어_세트를_마치면_그날_적립이_쌓이고_같은_날_다시_마쳐도_한_번만_센다() throws Exception {
        Account account = signUp();
        assertEquals(0, totalPoints(account), "새 계정의 총점은 0이다");
        WordLearningDefinition.Set set = wordSets(1).get(0);
        LocalDate start = today();

        solve(account, set, 0);
        // 완료 응답이 나가기 전에 적립이 끝나 있다 - 구간 요약을 읽지 않고 표에서 본다. 구간 1 x 10 x 별 3개 = 30.
        int afterFirst = storedTotal(account.userId());
        solve(account, set, 0);
        solve(account, set, set.items().size());
        assumeSameDay(start);
        assertEquals(30, afterFirst);
        assertEquals(30, totalPoints(account), "같은 날 두 번 더 마쳐도 그대로다");
        assertEquals(1, count("select count(*) from learning_point_grant where user_id = ?", account.userId()));
        assertTotalIsLedgerSum(account.userId());
    }

    @Test
    void 같은_날_별이_늘면_그날_적립이_그_별_기준으로_오르고_줄어든_재도전은_바꾸지_않는다() throws Exception {
        Account account = signUp();
        WordLearningDefinition.Set set = wordSets(2).get(0);
        LocalDate start = today();

        solve(account, set, set.items().size());   // 전부 틀림 - 별 1개
        int afterOneStar = storedTotal(account.userId());
        solve(account, set, 0);                    // 전부 맞음 - 별 3개
        int afterThreeStars = storedTotal(account.userId());
        solve(account, set, set.items().size());   // 다시 별 1개
        assumeSameDay(start);
        assertEquals(20, afterOneStar, "구간 2 x 10 x 별 1개");
        assertEquals(60, afterThreeStars, "구간 2 x 10 x 별 3개로 오른다");
        assertEquals(60, totalPoints(account), "줄어든 재도전은 적립을 바꾸지 않는다");
        assertEquals(3, jdbc.queryForObject("select stars from learning_point_grant where user_id = ?", Integer.class,
                account.userId()));
    }

    @Test
    void 날이_바뀌면_같은_세트도_다시_적립하고_경계는_KST_자정이다() throws Exception {
        Account account = signUp();
        WordLearningDefinition.Set set = wordSets(1).get(0);
        // KST 12월 1일 23:59와 12월 2일 00:01 - UTC 날짜는 같다.
        seedWord(account.userId(), set, set.items().size(), Instant.parse("2026-12-01T14:59:00Z"));
        seedWord(account.userId(), set, set.items().size(), Instant.parse("2026-12-01T15:01:00Z"));

        assertEquals(60, totalPoints(account));
        assertEquals(List.of(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2)), grantDates(account.userId()));
    }

    // === 세트 적립 - 억양 (AC 4) ===

    @Test
    void 억양_코스는_카드가_모두_채점된_뒤에만_적립하고_실패와_처리_중인_시도는_세지_않는다() throws Exception {
        Account account = signUp();
        IntonationLearningDefinition.Course course = courses(1).get(0);
        List<IntonationLearningDefinition.Card> cards = course.cards();
        assertEquals(3, cards.size(), "이 테스트는 카드 3장짜리 코스를 전제로 한다");
        LocalDate start = today();

        // 워커가 부르는 것과 같은 원장으로 채점을 끝낸다 - 커밋 뒤에 적립까지 한다.
        assertTrue(ledger.complete(seedProcessing(account.userId(), cards.get(0).cardId()), completed(95)));
        assertTrue(ledger.complete(seedProcessing(account.userId(), cards.get(1).cardId()), completed(95)));
        int afterTwoCards = storedTotal(account.userId());

        // 실패한 시도와 처리 중인 시도는 점수가 있어도 세지 않는다.
        seedCard(account.userId(), cards.get(2).cardId(), "FAILED", 100, Instant.now());
        seedCard(account.userId(), cards.get(2).cardId(), "RETRYABLE_FAILED", 100, Instant.now());
        String third = seedProcessing(account.userId(), cards.get(2).cardId());
        int withFailedAndProcessing = totalPoints(account);

        assertTrue(ledger.complete(third, completed(95)));
        int afterThreeCards = storedTotal(account.userId());
        int stars = find(courseList(account).get("courses"), "courseId", course.courseId()).get("stars").asInt();
        assumeSameDay(start);
        assertEquals(0, afterTwoCards, "카드 두 장으로는 적립이 없다");
        assertEquals(0, withFailedAndProcessing);
        // 세 장이 모두 오늘 한 번씩이라 그날의 별이 목록의 별과 같다 - 구간 1 x 10 x 별.
        assertTrue(stars >= 1);
        assertEquals(10 * stars, afterThreeCards);
        assertEquals(afterThreeCards, totalPoints(account));
    }

    @Test
    void 억양_코스를_여러_날에_나눠_마치면_마지막_카드를_마친_날에_적립하고_그_뒤로는_세_장을_다_한_날만_적립한다() throws Exception {
        Account account = signUp();
        IntonationLearningDefinition.Course course = courses(2).get(0);
        List<IntonationLearningDefinition.Card> cards = course.cards();
        assertEquals(3, cards.size(), "이 테스트는 카드 3장짜리 코스를 전제로 한다");

        seedCard(account.userId(), cards.get(0).cardId(), "COMPLETED", 80, kst(1, 10, 0));
        seedCard(account.userId(), cards.get(1).cardId(), "COMPLETED", 80, kst(2, 10, 0));
        assertEquals(0, totalPoints(account), "코스가 아직 완료되지 않았다");

        // 마지막 카드를 마친 날에 지금까지의 최고 점수로 적립한다 - 평균 80, 별 3개, 구간 2 x 10 x 3 = 60.
        seedCard(account.userId(), cards.get(2).cardId(), "COMPLETED", 80, kst(3, 10, 0));
        assertEquals(60, totalPoints(account));
        assertEquals(List.of(LocalDate.of(2026, 12, 3)), grantDates(account.userId()));
        assertEquals(kst(3, 10, 0), jdbc.queryForObject(
                "select earned_at from learning_point_grant where user_id = ?", Timestamp.class, account.userId())
                .toInstant(), "적립 시각은 쓴 때가 아니라 마지막 카드를 마친 때다");

        // 다른 날 카드 한 장만 다시 녹음하면 그날 적립은 없다.
        seedCard(account.userId(), cards.get(0).cardId(), "COMPLETED", 100, kst(5, 10, 0));
        assertEquals(60, totalPoints(account));

        // 세 장을 다 한 날은 그날 점수로 적립한다 - 전부 20점이면 별 1개, 구간 2 x 10 x 1 = 20.
        seedCourse(account.userId(), course, 20, kst(6, 10, 0));
        assertEquals(80, totalPoints(account));
        assertEquals(List.of(LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 6)), grantDates(account.userId()));
    }

    // === 구간 완주 보너스 (AC 5) ===

    @Test
    void 구간의_세트를_모두_마치면_완주_보너스가_한_번만_쌓인다() throws Exception {
        Account account = signUp();
        List<IntonationLearningDefinition.Course> courses = courses(1);
        List<WordLearningDefinition.Set> sets = wordSets(1);
        assertEquals(5, courses.size());
        assertEquals(4, sets.size());

        // 9개 가운데 8개만 마치면 보너스가 없다 - 세트 적립만 8 x 30.
        for (IntonationLearningDefinition.Course course : courses) {
            seedCourse(account.userId(), course, 100, kst(1, 10, 0));
        }
        for (WordLearningDefinition.Set set : sets.subList(0, 3)) {
            seedWord(account.userId(), set, set.items().size(), kst(1, 11, 0));
        }
        assertEquals(240, totalPoints(account));
        assertEquals(0, count("select count(*) from learning_point_level_bonus where user_id = ?", account.userId()));

        // 마지막 세트를 다음 날 마치면 그 세트의 30과 구간 1의 보너스 100이 쌓인다.
        seedWord(account.userId(), sets.get(3), sets.get(3).items().size(), kst(2, 9, 0));
        assertEquals(370, totalPoints(account));
        Map<String, Object> bonus = jdbc.queryForMap(
                "select level, points, earned_at from learning_point_level_bonus where user_id = ?", account.userId());
        assertEquals(1, bonus.get("level"));
        assertEquals(100, bonus.get("points"));
        assertEquals(kst(2, 9, 0), ((Timestamp) bonus.get("earned_at")).toInstant(), "마지막 세트가 처음 완료된 때다");

        // 다른 날 구간을 한 번 더 돌면 세트 적립 9 x 30만 더 쌓이고 보너스는 다시 주지 않는다.
        for (IntonationLearningDefinition.Course course : courses) {
            seedCourse(account.userId(), course, 100, kst(3, 10, 0));
        }
        for (WordLearningDefinition.Set set : sets) {
            seedWord(account.userId(), set, set.items().size(), kst(3, 11, 0));
        }
        assertEquals(640, totalPoints(account));
        assertEquals(1, count("select count(*) from learning_point_level_bonus where user_id = ?", account.userId()));
        assertTotalIsLedgerSum(account.userId());
    }

    // === 겹친 요청 (AC 6) ===

    @Test
    void 같은_완료_요청이_동시에_와도_한_번만_적립하고_총점은_적립_기록의_합이다() throws Exception {
        Account account = signUp();
        WordLearningDefinition.Set set = wordSets(1).get(1);
        String attemptId = startAndAnswerAll(account, set);
        int threads = 8;

        List<Integer> statuses = concurrently(threads, () -> authed(
                post("/v0/learning/word-attempts/" + attemptId + "/complete"), account.access())
                .andReturn().getResponse().getStatus());
        assertEquals(Collections.nCopies(threads, 200), statuses);
        assertEquals(1, count("select count(*) from learning_point_grant where user_id = ?", account.userId()));
        assertEquals(30, storedTotal(account.userId()));

        // 적립을 맞추는 일 자체가 겹쳐도 같다 - 지난 닷새의 기록을 표에 심고 여러 스레드가 동시에 맞춘다.
        for (int day = 1; day <= 5; day++) {
            seedWord(account.userId(), set, set.items().size(), kst(day, 10, 0));
        }
        List<Integer> totals = concurrently(threads, () -> points.settle(account.userId()));
        assertEquals(Collections.nCopies(threads, 180), totals, "누가 먼저 쓰든 모두 같은 총점을 본다");
        assertEquals(6, count("select count(*) from learning_point_grant where user_id = ?", account.userId()));
        assertTotalIsLedgerSum(account.userId());
    }

    // === 실패와 복구, 소급 (AC 7, AC 8) ===

    @Test
    void 적립이_실패해도_완료_응답은_그대로이고_전체_대조가_빠진_점수를_채운다() throws Exception {
        Account account = signUp();
        WordLearningDefinition.Set set = wordSets(3).get(0);
        // 적립 넣기만 실패하게 한다 - 기존 행은 검사하지 않고(not valid) 새 행은 전부 거부한다.
        jdbc.execute("alter table learning_point_grant add constraint ck_test_points_fail check (false) not valid");
        try {
            JsonNode result = solve(account, set, 0);   // 완료 200을 단언한다
            assertEquals(3, result.get("stars").asInt());
            assertEquals(0, totalPoints(account), "구간 요약도 200이고 저장된 총점을 준다");
            assertEquals(0, count("select count(*) from learning_point_grant where user_id = ?", account.userId()));
        } finally {
            jdbc.execute("alter table learning_point_grant drop constraint ck_test_points_fail");
        }
        assertTrue(find(setList(account).get("sets"), "setId", set.setId()).get("completed").asBoolean(),
                "세트 완료는 커밋됐다");

        // 전체 대조가 빠진 점수를 채운다 - 구간 3 x 10 x 별 3개 = 90.
        reconciliation.reconcileAll();
        assertEquals(90, storedTotal(account.userId()));

        // 여러 번 돌려도 결과가 같다.
        List<Map<String, Object>> rows = ledgerRows(account.userId());
        reconciliation.reconcileAll();
        reconciliation.reconcileAll();
        assertEquals(rows, ledgerRows(account.userId()));
        assertEquals(90, totalPoints(account));
    }

    @Test
    void 기능이_나가기_전에_마친_기록은_전체_대조가_날짜별로_소급한다() throws Exception {
        Account account = signUp();
        WordLearningDefinition.Set set = wordSets(4).get(0);
        IntonationLearningDefinition.Course course = courses(4).get(0);
        assertEquals(3, set.items().size(), "이 테스트는 문항 3개짜리 세트를 전제로 정답 수를 고른다");
        // 완료 지점을 거치지 않은 기록이다 - 구간 요약도 읽지 않고 전체 대조만 돌린다.
        seedWord(account.userId(), set, 3, kst(10, 9, 0));            // 별 3개 - 구간 4 x 10 x 3 = 120
        seedWord(account.userId(), set, 1, kst(11, 9, 0));            // 정답률 33, 별 2개 - 80
        seedCourse(account.userId(), course, 100, kst(10, 20, 0));    // 별 3개 - 120

        reconciliation.reconcileAll();

        assertEquals(320, storedTotal(account.userId()));
        assertEquals(List.of(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 11)),
                grantDates(account.userId()));
        // 닿은 시각은 대조를 돌린 때가 아니라 가장 늦은 적립의 시각이다 - 소급해도 실제로 마친 순서가 남는다.
        assertEquals(kst(11, 9, 0), jdbc.queryForObject(
                "select reached_at from learning_point_total where user_id = ?", Timestamp.class, account.userId())
                .toInstant());
        assertTotalIsLedgerSum(account.userId());
        assertEquals(320, totalPoints(account));
    }

    @Test
    void 현재_발행본이_아닌_기록은_적립하지_않는다() throws Exception {
        Account account = signUp();
        String current = wordRegistry.current().definition().contentVersion();
        List<String> older = jdbc.queryForList(
                "select content_version from word_learning_definition where content_version <> ?", String.class,
                current);
        assertFalse(older.isEmpty(), "앞선 단어 발행본이 있어야 한다 (V8)");
        WordLearningDefinition.Set oldSet = wordRegistry.get(older.get(0)).definition().sets().get(0);
        seedWord(account.userId(), older.get(0), oldSet, oldSet.items().size(), kst(1, 10, 0));

        assertEquals(0, totalPoints(account));
        assertEquals(0, count("select count(*) from learning_point_grant where user_id = ?", account.userId()));
    }

    // === 적립과 조회의 순서 (AC 9) ===

    @Test
    void 구간_요약은_완료_직후_적립이_아직_없어도_그_자리에서_맞춰_이번_점수를_싣는다() throws Exception {
        Account account = signUp();
        IntonationLearningDefinition.Course course = courses(5).get(0);
        // 채점 완료는 커밋됐고 적립은 아직 쓰이지 않은 순간을 만든다 - 완료 지점을 거치지 않고 표에 직접 심는다.
        seedCourse(account.userId(), course, 100, Instant.now());

        assertEquals(150, totalPoints(account), "구간 5 x 10 x 별 3개");
        assertEquals(150, storedTotal(account.userId()), "조회가 적립을 표에 썼다");
        assertEquals(150, totalPoints(account), "빠진 것이 없으면 다시 읽어도 그대로다");
        assertEquals(1, count("select count(*) from learning_point_grant where user_id = ?", account.userId()));
    }

    // === 탈퇴 (AC 10) ===

    @Test
    void 탈퇴하면_적립_기록과_총점이_남지_않고_탈퇴한_계정에는_적립하지_않는다() throws Exception {
        Account account = signUp();
        Account other = signUp();
        // 구간 1을 완주해 세 표 모두에 행을 만든다.
        for (IntonationLearningDefinition.Course course : courses(1)) {
            seedCourse(account.userId(), course, 100, kst(1, 10, 0));
        }
        for (WordLearningDefinition.Set set : wordSets(1)) {
            seedWord(account.userId(), set, set.items().size(), kst(1, 11, 0));
        }
        WordLearningDefinition.Set set = wordSets(1).get(0);
        seedWord(other.userId(), set, set.items().size(), kst(1, 12, 0));
        assertEquals(370, totalPoints(account));
        assertEquals(30, totalPoints(other));
        for (String table : POINT_TABLES) {
            assertTrue(count("select count(*) from " + table + " where user_id = ?", account.userId()) > 0, table);
        }

        authed(post("/v0/users/me/withdrawal"), account.access()).andExpect(status().isNoContent());

        for (String table : POINT_TABLES) {
            assertEquals(0, count("select count(*) from " + table + " where user_id = ?", account.userId()), table);
        }
        assertEquals(30, storedTotal(other.userId()), "다른 계정의 점수는 그대로다");

        // 탈퇴 뒤에 늦게 닿은 적립은 쓰지 않는다 - 탈퇴한 계정에 시도 행이 남아 있는 상황을 만들어 본다.
        seedWord(account.userId(), set, set.items().size(), kst(2, 10, 0));
        assertEquals(0, points.settle(account.userId()));
        reconciliation.reconcileAll();
        for (String table : POINT_TABLES) {
            assertEquals(0, count("select count(*) from " + table + " where user_id = ?", account.userId()), table);
        }
    }

    // === 도우미 ===

    private static final List<String> POINT_TABLES =
            List.of("learning_point_grant", "learning_point_level_bonus", "learning_point_total");

    private record Account(String access, UUID userId) {
    }

    /** 2026년 12월 {@code dayOfMonth}일의 KST 시각 - 지난 날짜로 고정해 지금 시각과 무관하게 한다. */
    private static Instant kst(int dayOfMonth, int hour, int minute) {
        return LocalDateTime.of(2026, 12, dayOfMonth, hour, minute).atZone(LearningAttendance.ZONE).toInstant();
    }

    private List<WordLearningDefinition.Set> wordSets(int level) {
        return wordRegistry.current().definition().sets().stream().filter(set -> set.level() == level).toList();
    }

    private List<IntonationLearningDefinition.Course> courses(int level) {
        return intonationRegistry.current().definition().courses().stream()
                .filter(course -> course.level() == level).toList();
    }

    private static AiAnalysisClient.Completed completed(int rawScore) {
        return new AiAnalysisClient.Completed(rawScore, "OK", "track1-test", "sv-0.5", List.of());
    }

    /** 채점을 기다리는 시도를 심는다 - 업로드와 전달을 거치지 않고 원장이 끝낼 자리만 만든다. */
    private String seedProcessing(UUID userId, String cardId) {
        String id = "la_" + UUID.randomUUID();
        jdbc.update("""
                        insert into intonation_learning_attempt
                            (id, user_id, content_version, card_id, idempotency_key, status, created_at)
                        values (?, ?, ?, ?, ?, 'PROCESSING', ?)
                        """, id, userId, intonationRegistry.current().definition().contentVersion(), cardId,
                "k-" + UUID.randomUUID(), Timestamp.from(Instant.now()));
        return id;
    }

    /** 끝난 억양 시도 하나를 현재 발행본에 심는다 - 접수와 종결 시각이 같다. */
    private void seedCard(UUID userId, String cardId, String status, Integer score, Instant at) {
        Timestamp time = Timestamp.from(at);
        jdbc.update("""
                        insert into intonation_learning_attempt
                            (id, user_id, content_version, card_id, idempotency_key, status, created_at, finished_at,
                             score)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """, "la_" + UUID.randomUUID(), userId,
                intonationRegistry.current().definition().contentVersion(), cardId, "k-" + UUID.randomUUID(), status,
                time, time, score);
    }

    /** 코스의 모든 카드에 같은 점수와 같은 시각의 완료 시도를 하나씩 심는다. */
    private void seedCourse(UUID userId, IntonationLearningDefinition.Course course, int score, Instant at) {
        for (IntonationLearningDefinition.Card card : course.cards()) {
            seedCard(userId, card.cardId(), "COMPLETED", score, at);
        }
    }

    private void seedWord(UUID userId, WordLearningDefinition.Set set, int correctCount, Instant at) {
        seedWord(userId, wordRegistry.current().definition().contentVersion(), set, correctCount, at);
    }

    /** 완료한 단어 시도를 표에 직접 심는다 - 완료 지점을 거치지 않는다. */
    private void seedWord(UUID userId, String contentVersion, WordLearningDefinition.Set set, int correctCount,
                          Instant at) {
        Timestamp time = Timestamp.from(at);
        jdbc.update("""
                        insert into word_set_attempt
                            (id, user_id, content_version, set_id, item_count, correct_count, started_at, completed_at)
                        values (?, ?, ?, ?, ?, ?, ?, ?)
                        """, "wa_" + UUID.randomUUID(), userId, contentVersion, set.setId(), set.items().size(),
                correctCount, time, time);
    }

    /** 세트 하나를 시작부터 완료까지 푼다 - 앞의 {@code wrongCount}개 문항은 틀린다. */
    private JsonNode solve(Account account, WordLearningDefinition.Set set, int wrongCount) throws Exception {
        String attemptId = startAndAnswer(account, set, wrongCount);
        return body(authed(post("/v0/learning/word-attempts/" + attemptId + "/complete"), account.access())
                .andExpect(status().isOk()));
    }

    /** 시도를 시작해 전 문항을 맞히기만 한다 - 완료는 부르지 않는다. */
    private String startAndAnswerAll(Account account, WordLearningDefinition.Set set) throws Exception {
        return startAndAnswer(account, set, 0);
    }

    private String startAndAnswer(Account account, WordLearningDefinition.Set set, int wrongCount) throws Exception {
        String attemptId = body(authed(post("/v0/learning/word-sets/" + set.setId() + "/attempts"), account.access())
                .andExpect(status().isCreated())).get("attemptId").asString();
        for (int i = 0; i < set.items().size(); i++) {
            WordLearningDefinition.Item item = set.items().get(i);
            String choice = i < wrongCount
                    ? item.choices().stream().map(WordLearningDefinition.Choice::choiceId)
                    .filter(id -> !id.equals(item.correctChoiceId())).findFirst().orElseThrow()
                    : item.correctChoiceId();
            authed(post("/v0/learning/word-attempts/" + attemptId + "/items/" + item.itemId() + "/answer")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Idempotency-Key", "k-" + item.itemId())
                    .content("{\"choiceId\":\"" + choice + "\"}"), account.access())
                    .andExpect(status().isOk());
        }
        return attemptId;
    }

    /** 같은 일을 여러 스레드가 한꺼번에 시작하게 한다. */
    private static <T> List<T> concurrently(int threads, Callable<T> task) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<T>> pending = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                pending.add(pool.submit(() -> {
                    start.await();
                    return task.call();
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : pending) {
                results.add(future.get(60, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private int totalPoints(Account account) throws Exception {
        return levels(account).get("totalPoints").asInt();
    }

    private JsonNode levels(Account account) throws Exception {
        return body(authed(get("/v0/learning/levels"), account.access()).andExpect(status().isOk()));
    }

    private JsonNode courseList(Account account) throws Exception {
        return body(authed(get("/v0/learning/intonation-courses"), account.access()).andExpect(status().isOk()));
    }

    private JsonNode setList(Account account) throws Exception {
        return body(authed(get("/v0/learning/word-sets"), account.access()).andExpect(status().isOk()));
    }

    /** 표에 저장된 총점 - 구간 요약을 읽지 않으므로 적립을 맞추지 않는다. */
    private int storedTotal(UUID userId) {
        return count("select coalesce((select total_points from learning_point_total where user_id = ?), 0)", userId);
    }

    /** 총점은 늘 두 적립 표의 합이다 (AC 6). */
    private void assertTotalIsLedgerSum(UUID userId) {
        int ledgerSum = count("""
                select coalesce(sum(points), 0) from (
                    select points from learning_point_grant where user_id = ?
                    union all
                    select points from learning_point_level_bonus where user_id = ?) earned
                """, userId, userId);
        assertEquals(ledgerSum, storedTotal(userId));
    }

    private List<LocalDate> grantDates(UUID userId) {
        return jdbc.query("select earned_on from learning_point_grant where user_id = ? order by earned_on, set_id",
                (rs, rowNum) -> rs.getDate(1).toLocalDate(), userId);
    }

    /** 이 계정의 세 표를 통째로 - 대조를 다시 돌려도 한 글자도 바뀌지 않는지 본다. */
    private List<Map<String, Object>> ledgerRows(UUID userId) {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.addAll(jdbc.queryForList(
                "select * from learning_point_grant where user_id = ? order by content_version, set_id, earned_on",
                userId));
        rows.addAll(jdbc.queryForList("select * from learning_point_level_bonus where user_id = ? order by level",
                userId));
        rows.addAll(jdbc.queryForList("select * from learning_point_total where user_id = ?", userId));
        return rows;
    }

    private static LocalDate today() {
        return LearningAttendance.attendanceDate(Instant.now());
    }

    /**
     * 날짜에 걸린 단언 바로 앞에서 부른다 ({@code LearningProgressApiTest}와 같은 이유). 완료 API는 실제 시각으로 적립 날짜를
     * 정하므로 실행 도중 KST 자정을 지나면 정상 구현도 하루가 갈린다 - 그때는 판정할 수 없어 실패 대신 건너뛴다.
     */
    private static void assumeSameDay(LocalDate start) {
        assumeTrue(start.equals(today()), "실행 도중 KST 자정을 지나 날짜 판정을 건너뛴다");
    }

    private static JsonNode find(JsonNode items, String idField, String id) {
        for (JsonNode item : items) {
            if (item.get(idField).asString().equals(id)) {
                return item;
            }
        }
        throw new AssertionError(id + "가 목록에 없다: " + items);
    }

    private int count(String sql, Object... args) {
        Integer value = jdbc.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
    }

    private ResultActions authed(MockHttpServletRequestBuilder request, String access) throws Exception {
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + access));
    }

    private Account signUp() throws Exception {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("provider", "KAKAO");
        request.put("accessToken", "fake:sub-" + UUID.randomUUID());
        request.put("privacyConsent", true);
        request.put("privacyPolicyVersion", POLICY_VERSION);
        String access = body(mockMvc.perform(post("/v0/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())).get("accessToken").asString();
        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("email", "user@example.com");
        profile.put("name", "박유현");
        profile.put("birthDate", "1999-03-02");
        profile.put("gender", "MALE");
        profile.put("region", "GYEONGNAM");
        mockMvc.perform(put("/v0/users/me/profile")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + access)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(profile)))
                .andExpect(status().isOk());
        UUID userId = UUID.fromString(body(authed(get("/v0/users/me"), access).andExpect(status().isOk()))
                .get("user").get("id").asString());
        return new Account(access, userId);
    }

    private JsonNode body(ResultActions actions) throws Exception {
        return objectMapper.readTree(actions.andReturn().getResponse().getContentAsString());
    }
}
