package app.accentury.backend.learning;

import app.accentury.backend.IntegrationTest;
import app.accentury.backend.SteppingClock;
import app.accentury.backend.auth.AppUserRepository;
import app.accentury.backend.common.AccenturyProperties;
import app.accentury.backend.common.ApiException;
import app.accentury.backend.common.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 전국 순위의 실행 가능한 명세 (KAN-387, 명세서 §3.23) - 실제 PostgreSQL 위에서 가짜 IdP로 돈다.
 * <p>
 * 순위는 총점 표만 보고 정해지므로, 순서가 걸린 테스트는 총점과 별명을 표에 직접 심는다 - 부르는 계정만 실제 가입을 거쳐
 * 토큰을 받는다. 적립에서 순위까지 이어지는 길은 실제 완료 API로 본다. 테스트마다 점수와 별명과 시도 표를 비워 순위 번호가
 * 앞 테스트의 계정에 밀리지 않게 한다.
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = "accentury.auth.fake-idp=true")
@ExtendWith(OutputCaptureExtension.class)
class LeaderboardApiTest extends IntegrationTest {

    private static final String POLICY_VERSION = AccenturyProperties.Auth.PRIVACY_POLICY_VERSION;
    private static final Pattern ALIAS_SHAPE = Pattern.compile("^\\S+ \\S+ [1-9][0-9]{2}$");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private WordLearningRegistry wordRegistry;

    @Autowired
    private LearningPointReconciliation reconciliation;

    @Autowired
    private AppUserRepository users;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void emptyLeaderboard() {
        jdbc.execute("""
                truncate table learning_point_total, learning_point_grant, learning_point_level_bonus,
                               leaderboard_alias, word_set_attempt, intonation_learning_attempt cascade
                """);
    }

    // === 인증 (AC 8) ===

    @Test
    void 토큰이_없으면_401이고_게스트_토큰은_403이다() throws Exception {
        mockMvc.perform(get("/v0/learning/leaderboard")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_TOKEN_INVALID"));
        mockMvc.perform(post("/v0/learning/leaderboard/alias")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_TOKEN_INVALID"));

        String guest = guestToken();
        authed(get("/v0/learning/leaderboard"), guest).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_GUEST_NOT_ALLOWED"));
        authed(post("/v0/learning/leaderboard/alias"), guest).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_GUEST_NOT_ALLOWED"));
        assertEquals(0, count("select count(*) from leaderboard_alias"), "게스트에게는 별명을 만들지 않는다");
    }

    // === 순위 (AC 2, AC 3) ===

    @Test
    void 순위는_총점이_높은_순이고_동점은_먼저_닿은_계정이_위이며_번호가_겹치지_않는다() throws Exception {
        Account me = signUp();
        UUID top = seedMember(500, kst(5, 9, 0), "시험 하나 101");
        // 총점도 닿은 시각도 같은 두 계정은 계정 id 순서로 가른다 - PostgreSQL의 uuid 순서는 글자 순서와 같다.
        UUID tiedA = seedMember(300, kst(1, 9, 0), "시험 둘 102");
        UUID tiedB = seedMember(300, kst(1, 9, 0), "시험 셋 103");
        UUID later = seedMember(300, kst(3, 9, 0), "시험 넷 104");
        seedMember(100, kst(1, 8, 0), "시험 다섯 105");
        seedTotal(me.userId(), 300, kst(2, 9, 0));
        seedAlias(me.userId(), "시험 나 106");
        List<UUID> tied = new ArrayList<>(List.of(tiedA, tiedB));
        tied.sort(Comparator.comparing(UUID::toString));

        JsonNode board = leaderboard(me);

        assertEquals(6, board.get("participantCount").asInt());
        List<String> expected = List.of(
                "1|" + aliasOf(top) + "|500|false",
                "2|" + aliasOf(tied.get(0)) + "|300|false",
                "3|" + aliasOf(tied.get(1)) + "|300|false",
                "4|시험 나 106|300|true",
                "5|" + aliasOf(later) + "|300|false",
                "6|시험 다섯 105|100|false");
        assertEquals(expected, lines(board.get("entries")));
        assertEquals(4, board.get("me").get("rank").asInt(), "같은 300점이어도 먼저 닿은 두 계정 다음이다");
        assertEquals("시험 나 106", board.get("me").get("alias").asString());
        assertEquals(300, board.get("me").get("points").asInt());
    }

    @Test
    void 백_위_밖의_계정도_자기_순위와_점수를_받고_목록은_상위_백_명이다() throws Exception {
        Account me = signUp();
        for (int i = 1; i <= 120; i++) {
            seedMember(1_000 + i, kst(1, 9, 0), "시험 계정 " + (100 + i));
        }
        seedTotal(me.userId(), 5, kst(2, 9, 0));

        JsonNode board = leaderboard(me);
        assertEquals(100, board.get("entries").size());
        assertEquals(1, board.get("entries").get(0).get("rank").asInt());
        assertEquals(1_120, board.get("entries").get(0).get("points").asInt());
        assertEquals(100, board.get("entries").get(99).get("rank").asInt());
        assertEquals(1_021, board.get("entries").get(99).get("points").asInt());
        for (JsonNode entry : board.get("entries")) {
            assertFalse(entry.get("me").asBoolean(), "100위 밖의 계정은 목록에 없다");
        }
        assertEquals(121, board.get("participantCount").asInt());
        assertEquals(121, board.get("me").get("rank").asInt());
        assertEquals(5, board.get("me").get("points").asInt());

        // 상위에 들면 목록의 그 줄이 나다.
        jdbc.update("update learning_point_total set total_points = 99999 where user_id = ?", me.userId());
        board = leaderboard(me);
        assertEquals(1, board.get("me").get("rank").asInt());
        assertTrue(board.get("entries").get(0).get("me").asBoolean());
        assertEquals(board.get("me").get("alias").asString(), board.get("entries").get(0).get("alias").asString());
    }

    @Test
    void 점수가_없는_계정은_순위표에_없고_내_순위가_비어_있다() throws Exception {
        Account me = signUp();
        seedMember(30, kst(1, 9, 0), "시험 하나 101");
        seedMember(20, kst(1, 9, 0), "시험 둘 102");

        JsonNode board = leaderboard(me);

        assertEquals(2, board.get("participantCount").asInt(), "점수가 없는 계정은 참여 인원에 들지 않는다");
        assertEquals(2, board.get("entries").size());
        assertTrue(board.get("me").get("rank").isNull());
        assertEquals(0, board.get("me").get("points").asInt());
        // 점수가 없어도 순위를 조회하면 별명이 생긴다 - 화면의 내 줄에 이름이 있다.
        String alias = board.get("me").get("alias").asString();
        assertTrue(ALIAS_SHAPE.matcher(alias).matches(), alias);
        assertEquals(alias, aliasOf(me.userId()));
        assertEquals(alias, leaderboard(me).get("me").get("alias").asString(), "다시 조회해도 같은 별명이다");
    }

    // === 싣지 않는 값 (AC 4) ===

    @Test
    void 응답에는_순위와_별명과_점수만_있고_계정을_가리키는_값이_없다(CapturedOutput output) throws Exception {
        Account me = signUp();
        UUID other = seedMember(50, kst(1, 9, 0), "시험 하나 101");
        seedTotal(me.userId(), 40, kst(1, 9, 0));
        // 로그인 제공자가 준 닉네임과 프로필 이미지가 있는 계정이어도 싣지 않는다.
        jdbc.update("update app_user set nickname = ?, profile_image_url = ? where id in (?, ?)",
                "비공개닉네임", "https://img.test/secret.png", me.userId(), other);

        String raw = authed(get("/v0/learning/leaderboard"), me.access()).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andReturn().getResponse().getContentAsString();
        JsonNode board = objectMapper.readTree(raw);

        assertEquals(Set.of("participantCount", "entries", "me"), fields(board));
        for (JsonNode entry : board.get("entries")) {
            assertEquals(Set.of("rank", "alias", "points", "me"), fields(entry));
        }
        assertEquals(Set.of("rank", "alias", "points"), fields(board.get("me")));
        for (String secret : List.of(me.userId().toString(), other.toString(), "user@example.com", "박유현",
                "GYEONGNAM", "비공개닉네임", "secret.png", "1999-03-02")) {
            assertFalse(raw.contains(secret), secret);
        }

        // 로그에는 별명이 남지 않는다 - 다시 뽑은 별명도 마찬가지다.
        String myAlias = board.get("me").get("alias").asString();
        String rerolled = reroll(me).get("alias").asString();
        for (String alias : List.of(myAlias, rerolled, "시험 하나 101")) {
            assertFalse(output.getAll().contains(alias), alias);
        }
    }

    // === 적립에서 순위까지 (AC 1, AC 5) ===

    @Test
    void 세트를_마친_직후_조회하면_방금_점수가_순위에_들어_있다() throws Exception {
        Account me = signUp();
        UUID rival = seedMember(20, kst(1, 9, 0), "시험 하나 101");
        WordLearningDefinition.Set set = level1Sets().get(0);
        assertEquals(1, leaderboard(me).get("participantCount").asInt(), "아직 경쟁자 혼자다");

        // 구간 1의 세트를 다 맞히면 30점 - 20점인 경쟁자를 앞선다.
        solve(me, set);
        // 순위를 조회하지 않아도 적립과 같은 트랜잭션에서 별명이 생겼다.
        String alias = aliasOf(me.userId());
        assertTrue(ALIAS_SHAPE.matcher(alias).matches(), alias);
        JsonNode board = leaderboard(me);
        assertEquals(2, board.get("participantCount").asInt());
        assertEquals(1, board.get("me").get("rank").asInt());
        assertEquals(30, board.get("me").get("points").asInt());
        assertEquals(alias, board.get("me").get("alias").asString());
        assertEquals(List.of("1|" + alias + "|30|true", "2|시험 하나 101|20|false"), lines(board.get("entries")));

        // 경쟁자의 점수가 오르면 다음 조회에 바로 보인다 - 캐시가 없다.
        jdbc.update("update learning_point_total set total_points = 40, reached_at = ? where user_id = ?",
                Timestamp.from(Instant.now()), rival);
        assertEquals(2, leaderboard(me).get("me").get("rank").asInt());

        // 적립이 아직 쓰이지 않은 순간에 조회해도 그 자리에서 맞춘다 - 완료 지점을 거치지 않은 기록을 심어 본다.
        Account late = signUp();
        seedCompletedWord(late.userId(), level1Sets().get(1), kst(1, 10, 0));
        board = leaderboard(late);
        assertEquals(30, board.get("me").get("points").asInt());
        assertEquals(3, board.get("participantCount").asInt());
        // 40점, 30점(12-01에 닿음), 30점(오늘 닿음) 순서다 - 먼저 닿은 쪽이 위다.
        assertEquals(2, board.get("me").get("rank").asInt());
    }

    @Test
    void 겹치는_별명_후보가_나오면_다른_후보를_뽑아_두_계정이_같은_별명을_갖지_않는다() throws Exception {
        Account first = signUp();
        Account second = signUp();
        long seed = 386;
        String firstCandidate = LeaderboardAliasWords.random(new Random(seed));
        // 같은 씨앗의 난수는 같은 후보를 낸다 - 두 번째 계정의 첫 후보가 반드시 겹친다.
        String firstAlias = aliases(new Random(seed)).ensure(first.userId()).orElseThrow();
        String secondAlias = aliases(new Random(seed)).ensure(second.userId()).orElseThrow();

        assertEquals(firstCandidate, firstAlias);
        assertNotEquals(firstAlias, secondAlias);
        assertTrue(ALIAS_SHAPE.matcher(secondAlias).matches(), secondAlias);
        assertEquals(2, count("select count(distinct alias) from leaderboard_alias"));
        // 이미 있는 계정은 다시 불러도 그대로다.
        assertEquals(firstAlias, aliases(new Random(1)).ensure(first.userId()).orElseThrow());
        assertEquals(2, count("select count(*) from leaderboard_alias"));
    }

    @Test
    void 전체_대조는_별명이_없는_계정에_별명을_만들고_그동안_그_계정은_줄에서만_빠진다() throws Exception {
        Account me = signUp();
        UUID noAlias = seedAccount();
        seedTotal(noAlias, 500, kst(1, 9, 0));
        seedMember(300, kst(1, 9, 0), "시험 하나 101");
        seedTotal(me.userId(), 100, kst(1, 9, 0));

        // 별명이 없는 1위는 줄에서 빠지지만 다른 줄의 번호와 참여 인원은 그대로다.
        JsonNode board = leaderboard(me);
        assertEquals(3, board.get("participantCount").asInt());
        assertEquals(3, board.get("me").get("rank").asInt());
        assertEquals(List.of(2, 3), ranks(board.get("entries")));

        reconciliation.reconcileAll();

        String filled = aliasOf(noAlias);
        assertTrue(ALIAS_SHAPE.matcher(filled).matches(), filled);
        board = leaderboard(me);
        assertEquals(List.of(1, 2, 3), ranks(board.get("entries")));
        assertEquals(filled, board.get("entries").get(0).get("alias").asString());
    }

    // === 다시 뽑기 (AC 6) ===

    @Test
    void 별명을_다시_뽑으면_다른_별명으로_바뀌고_하루_다섯_번을_넘으면_거절된다() throws Exception {
        Account me = signUp();
        LocalDate start = today();
        String current = leaderboard(me).get("me").get("alias").asString();
        List<String> seen = new ArrayList<>(List.of(current));

        for (int i = 0; i < 5; i++) {
            JsonNode response = body(authed(post("/v0/learning/leaderboard/alias"), me.access())
                    .andExpect(status().isOk())
                    .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store")));
            String next = response.get("alias").asString();
            seen.add(next);
        }
        ResultActions sixth = authed(post("/v0/learning/leaderboard/alias"), me.access());
        String afterSixth = aliasOf(me.userId());
        assumeSameDay(start);

        for (int i = 1; i < seen.size(); i++) {
            assertNotEquals(seen.get(i - 1), seen.get(i), (i) + "번째 다시 뽑기는 직전 별명과 달라야 한다");
            assertTrue(ALIAS_SHAPE.matcher(seen.get(i)).matches(), seen.get(i));
        }
        sixth.andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("LEARNING_ALIAS_LIMIT_EXCEEDED"))
                .andExpect(jsonPath("$.retryable").value(false))
                .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER));
        assertEquals(seen.getLast(), afterSixth, "거절된 다시 뽑기는 별명을 바꾸지 않는다");
        assertEquals(seen.getLast(), leaderboard(me).get("me").get("alias").asString(), "순위표에 새 별명이 보인다");
    }

    @Test
    void 다시_뽑기_한도는_KST_자정에_새로_시작한다() throws Exception {
        Account me = signUp();
        // 고정 시계 - 처음은 KST 2026-08-06 09:00이다.
        SteppingClock clock = new SteppingClock();
        LeaderboardAliases aliases = new LeaderboardAliases(jdbcClient, users, transactionTemplate, new SecureRandom(),
                clock);
        for (int i = 0; i < AccenturyProperties.Learning.ALIAS_REROLL_DAILY_LIMIT; i++) {
            aliases.reroll(me.userId());
        }
        ApiException rejected = assertThrows(ApiException.class, () -> aliases.reroll(me.userId()));
        assertEquals(ErrorCode.LEARNING_ALIAS_LIMIT_EXCEEDED, rejected.code());

        // 같은 날 밤 23:59에도 거절이고, 자정을 넘기면 다시 뽑을 수 있다.
        clock.advance(Duration.ofHours(14).plusMinutes(59));
        assertThrows(ApiException.class, () -> aliases.reroll(me.userId()));
        clock.advance(Duration.ofMinutes(2));
        String before = aliasOf(me.userId());
        assertNotEquals(before, aliases.reroll(me.userId()));
        assertEquals(1, count("select reroll_count from leaderboard_alias where user_id = ?", me.userId()));
    }

    @Test
    void 같은_순간_다른_계정과_같은_후보를_고르면_처음부터_다시_뽑는다() throws Exception {
        Account me = signUp();
        String before = leaderboard(me).get("me").get("alias").asString();
        // 첫 시도만 유일 제약 위반으로 깨진다 - 비어 있는 것을 확인한 후보를 다른 계정이 먼저 커밋한 경우다.
        AtomicInteger attempts = new AtomicInteger();
        LeaderboardAliases aliases = new LeaderboardAliases(jdbcClient, users, collidingFirst(1, attempts),
                new SecureRandom(), Clock.systemUTC());

        String after = aliases.reroll(me.userId());

        assertEquals(2, attempts.get());
        assertNotEquals(before, after);
        assertEquals(after, aliasOf(me.userId()));
        assertEquals(1, count("select reroll_count from leaderboard_alias where user_id = ?", me.userId()),
                "깨진 시도는 하루 횟수에 들지 않는다");
    }

    @Test
    void 다시_뽑기가_계속_겹쳐도_예외에_별명이_실리지_않는다() throws Exception {
        Account me = signUp();
        String before = leaderboard(me).get("me").get("alias").asString();
        AtomicInteger attempts = new AtomicInteger();
        LeaderboardAliases aliases = new LeaderboardAliases(jdbcClient, users, collidingFirst(99, attempts),
                new SecureRandom(), Clock.systemUTC());

        IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> aliases.reroll(me.userId()));

        assertEquals(3, attempts.get(), "같은 순간의 겹침은 세 번까지 처음부터 다시 한다");
        // DB의 유일 제약 오류 문구에는 겹친 별명이 들어 있다 - 그 예외를 그대로 던지거나 원인으로 달면 전역 처리기가
        // 로그에 남긴다.
        assertFalse(thrown.getMessage().contains(COLLIDED_ALIAS), thrown.getMessage());
        assertNull(thrown.getCause());
        assertEquals(before, aliasOf(me.userId()), "실패한 다시 뽑기는 별명을 바꾸지 않는다");
    }

    // === 탈퇴 (AC 7) ===

    @Test
    void 탈퇴하면_순위표에서_바로_빠지고_별명이_남지_않는다() throws Exception {
        Account leaving = signUp();
        Account staying = signUp();
        solve(leaving, level1Sets().get(0));
        seedTotal(staying.userId(), 10, kst(1, 9, 0));
        JsonNode before = leaderboard(staying);
        assertEquals(2, before.get("participantCount").asInt());
        assertEquals(2, before.get("me").get("rank").asInt());
        String leavingAlias = aliasOf(leaving.userId());

        authed(post("/v0/users/me/withdrawal"), leaving.access()).andExpect(status().isNoContent());

        JsonNode after = leaderboard(staying);
        assertEquals(1, after.get("participantCount").asInt());
        assertEquals(1, after.get("me").get("rank").asInt());
        assertEquals(1, after.get("entries").size());
        assertFalse(after.toString().contains(leavingAlias));
        assertEquals(0, count("select count(*) from leaderboard_alias where user_id = ?", leaving.userId()));
        assertEquals(0, count("select count(*) from learning_point_total where user_id = ?", leaving.userId()));
        // 탈퇴한 계정에는 별명을 다시 만들지 않는다.
        assertTrue(aliases(new Random(1)).ensure(leaving.userId()).isEmpty());
        assertEquals(0, count("select count(*) from leaderboard_alias where user_id = ?", leaving.userId()));
    }

    // === 요청 제한 ===

    @Test
    void 순위_조회와_다시_뽑기는_계정당_분당_서른_번을_한_통으로_센다() throws Exception {
        Account me = signUp();
        // 분 경계를 지나면 통이 새로 시작하므로 정확히 31번째가 아니라 "30번은 넘기고 곧 막힌다"를 본다.
        int allowed = 0;
        ResultActions limited = null;
        for (int i = 0; i < 61 && limited == null; i++) {
            ResultActions response = authed(get("/v0/learning/leaderboard"), me.access());
            if (response.andReturn().getResponse().getStatus() == 429) {
                limited = response;
            } else {
                response.andExpect(status().isOk());
                allowed++;
            }
        }
        assertTrue(allowed >= AccenturyProperties.Learning.LEADERBOARD_RATE_LIMIT_PER_MINUTE, "허용 " + allowed + "번");
        assertTrue(limited != null, "61번 안에 막혀야 한다");
        limited.andExpect(jsonPath("$.code").value("RATE_LIMITED"))
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER));
        // 다시 뽑기도 같은 통이다 - 다른 계정은 영향을 받지 않는다.
        authed(post("/v0/learning/leaderboard/alias"), me.access()).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
        authed(get("/v0/learning/leaderboard"), signUp().access()).andExpect(status().isOk());
    }

    // === 조회 시간 (AC 9) ===

    @Test
    void 계정이_만_개여도_순위를_조회마다_계산한다() throws Exception {
        Account me = signUp();
        jdbc.update("""
                insert into app_user (id, provider, provider_user_id, privacy_consent_at, privacy_policy_version,
                                      created_at, updated_at)
                select gen_random_uuid(), 'KAKAO', ?::text || '-' || g, now(), ?, now(), now()
                  from generate_series(1, 10000) g
                """, "perf-" + UUID.randomUUID(), POLICY_VERSION);
        jdbc.execute("""
                insert into learning_point_total (user_id, total_points, reached_at)
                select id, 10 * row_number() over (order by provider_user_id), now() - interval '1 day'
                  from app_user where provider_user_id like 'perf-%'
                   and not exists (select 1 from learning_point_total t where t.user_id = app_user.id)
                """);
        jdbc.execute("""
                insert into leaderboard_alias (user_id, alias, created_at, updated_at)
                select t.user_id, '시험 ' || t.total_points, now(), now() from learning_point_total t
                """);
        jdbc.execute("analyze learning_point_total");
        jdbc.execute("analyze leaderboard_alias");
        // 10, 20, ..., 100000점 사이의 한가운데 - 50010점부터 100000점까지 5000명이 앞에 있다.
        seedTotal(me.userId(), 50_005, kst(1, 9, 0));

        JsonNode board = leaderboard(me);
        long started = System.nanoTime();
        int rounds = 20;
        for (int i = 0; i < rounds; i++) {
            board = leaderboard(me);
        }
        long averageMs = (System.nanoTime() - started) / rounds / 1_000_000;
        System.out.println("KAN-387 순위 조회 평균 응답 시간(ms) = " + averageMs + " (점수가 있는 계정 "
                + count("select count(*) from learning_point_total") + "개, 내 순위 "
                + board.get("me").get("rank").asInt() + "위)");

        assertEquals(10_001, board.get("participantCount").asInt());
        assertEquals(5_001, board.get("me").get("rank").asInt());
        assertEquals(100, board.get("entries").size());
        assertEquals(100_000, board.get("entries").get(0).get("points").asInt());
        assertEquals("시험 100000", board.get("entries").get(0).get("alias").asString());
        assertEquals(99_010, board.get("entries").get(99).get("points").asInt());
    }

    // === 도우미 ===

    private record Account(String access, UUID userId) {
    }

    /** 2026년 12월 {@code dayOfMonth}일의 KST 시각 - 지난 날짜로 고정한다. */
    private static Instant kst(int dayOfMonth, int hour, int minute) {
        return LocalDateTime.of(2026, 12, dayOfMonth, hour, minute).atZone(LearningAttendance.ZONE).toInstant();
    }

    private static final String COLLIDED_ALIAS = "시험 겹침 101";

    /** 처음 {@code failures}번의 트랜잭션을 별명 유일 제약 위반으로 깨는 트랜잭션 틀 - 그 뒤로는 실제로 실행한다. */
    private TransactionTemplate collidingFirst(int failures, AtomicInteger attempts) {
        return new TransactionTemplate(Objects.requireNonNull(transactionTemplate.getTransactionManager())) {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                if (attempts.incrementAndGet() <= failures) {
                    throw new DuplicateKeyException("ERROR: duplicate key value violates unique constraint "
                            + "\"ux_leaderboard_alias_alias\" Detail: Key (alias)=(" + COLLIDED_ALIAS
                            + ") already exists.");
                }
                return super.execute(action);
            }
        };
    }

    private LeaderboardAliases aliases(Random random) {
        return new LeaderboardAliases(jdbcClient, users, transactionTemplate, random, Clock.systemUTC());
    }

    private List<WordLearningDefinition.Set> level1Sets() {
        return wordRegistry.current().definition().sets().stream().filter(set -> set.level() == 1).toList();
    }

    /** 가입 절차 없이 계정 행만 심는다 - 순위표의 다른 줄이 될 계정이다. */
    private UUID seedAccount() {
        UUID id = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("""
                        insert into app_user (id, provider, provider_user_id, privacy_consent_at,
                                              privacy_policy_version, created_at, updated_at)
                        values (?, 'KAKAO', ?, ?, ?, ?, ?)
                        """, id, "seed-" + id, now, POLICY_VERSION, now, now);
        return id;
    }

    /** 총점과 별명이 있는 계정 하나를 심는다. */
    private UUID seedMember(int points, Instant reachedAt, String alias) {
        UUID id = seedAccount();
        seedTotal(id, points, reachedAt);
        seedAlias(id, alias);
        return id;
    }

    private void seedTotal(UUID userId, int points, Instant reachedAt) {
        jdbc.update("insert into learning_point_total (user_id, total_points, reached_at) values (?, ?, ?)", userId,
                points, Timestamp.from(reachedAt));
    }

    private void seedAlias(UUID userId, String alias) {
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("insert into leaderboard_alias (user_id, alias, created_at, updated_at) values (?, ?, ?, ?)",
                userId, alias, now, now);
    }

    /** 전부 맞힌 단어 시도를 표에 직접 심는다 - 완료 지점을 거치지 않아 적립이 따라오지 않는다. */
    private void seedCompletedWord(UUID userId, WordLearningDefinition.Set set, Instant at) {
        Timestamp time = Timestamp.from(at);
        jdbc.update("""
                        insert into word_set_attempt
                            (id, user_id, content_version, set_id, item_count, correct_count, started_at, completed_at)
                        values (?, ?, ?, ?, ?, ?, ?, ?)
                        """, "wa_" + UUID.randomUUID(), userId, wordRegistry.current().definition().contentVersion(),
                set.setId(), set.items().size(), set.items().size(), time, time);
    }

    /** 세트 하나를 전부 맞혀 완료한다 - 완료 API가 적립까지 한다. */
    private void solve(Account account, WordLearningDefinition.Set set) throws Exception {
        String attemptId = body(authed(post("/v0/learning/word-sets/" + set.setId() + "/attempts"), account.access())
                .andExpect(status().isCreated())).get("attemptId").asString();
        for (WordLearningDefinition.Item item : set.items()) {
            authed(post("/v0/learning/word-attempts/" + attemptId + "/items/" + item.itemId() + "/answer")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Idempotency-Key", "k-" + item.itemId())
                    .content("{\"choiceId\":\"" + item.correctChoiceId() + "\"}"), account.access())
                    .andExpect(status().isOk());
        }
        authed(post("/v0/learning/word-attempts/" + attemptId + "/complete"), account.access())
                .andExpect(status().isOk());
    }

    private JsonNode leaderboard(Account account) throws Exception {
        return body(authed(get("/v0/learning/leaderboard"), account.access()).andExpect(status().isOk()));
    }

    private JsonNode reroll(Account account) throws Exception {
        return body(authed(post("/v0/learning/leaderboard/alias"), account.access()).andExpect(status().isOk()));
    }

    private String aliasOf(UUID userId) {
        return jdbc.queryForObject("select alias from leaderboard_alias where user_id = ?", String.class, userId);
    }

    /** 순위표의 줄을 「순위|별명|점수|나인가」 한 줄씩으로. */
    private static List<String> lines(JsonNode entries) {
        List<String> lines = new ArrayList<>();
        for (JsonNode entry : entries) {
            lines.add(entry.get("rank").asInt() + "|" + entry.get("alias").asString() + "|"
                    + entry.get("points").asInt() + "|" + entry.get("me").asBoolean());
        }
        return lines;
    }

    private static List<Integer> ranks(JsonNode entries) {
        List<Integer> ranks = new ArrayList<>();
        for (JsonNode entry : entries) {
            ranks.add(entry.get("rank").asInt());
        }
        return ranks;
    }

    private static Set<String> fields(JsonNode node) {
        return new TreeSet<>(node.propertyNames());
    }

    private static LocalDate today() {
        return LearningAttendance.attendanceDate(Instant.now());
    }

    /** 하루 한도가 걸린 단언 앞에서 부른다 - 실행 도중 KST 자정을 지나면 한도가 새로 시작해 판정할 수 없다. */
    private static void assumeSameDay(LocalDate start) {
        assumeTrue(start.equals(today()), "실행 도중 KST 자정을 지나 날짜 판정을 건너뛴다");
    }

    private int count(String sql, Object... args) {
        Integer value = jdbc.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
    }

    private ResultActions authed(MockHttpServletRequestBuilder request, String access) throws Exception {
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + access));
    }

    /** 게스트 계정의 Access 토큰 - 발급은 IP당 하루 10개라 접속 IP를 매번 바꾼다. */
    private String guestToken() throws Exception {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        String ip = "10." + random.nextInt(256) + "." + random.nextInt(256) + "." + random.nextInt(1, 255);
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("privacyConsent", true);
        request.put("privacyPolicyVersion", POLICY_VERSION);
        return body(mockMvc.perform(post("/v0/auth/guest").with(servletRequest -> {
                    servletRequest.setRemoteAddr(ip);
                    return servletRequest;
                }).contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())).get("accessToken").asString();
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
