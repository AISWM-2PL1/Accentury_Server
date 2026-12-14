package app.accentury.backend.auth;

import app.accentury.backend.IntegrationTest;
import app.accentury.backend.common.AccenturyProperties;
import app.accentury.backend.common.ApiException;
import app.accentury.backend.common.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 돌아올 수 없는 게스트 계정의 파기 (KAN-329 AC 6, 명세서 §3.21, §5.5) - 실제 PostgreSQL 위에서 돈다.
 * <p>
 * "30일 동안 쓰지 않음"은 토큰 행의 만료 시각이 만드는 상태다. 그 끝 상태(만료되지 않은 행이 없음)를 로그아웃이나 만료
 * 시각을 과거로 돌리는 것으로 만들어 본다 - 잡이 보는 것도 그 행의 유무뿐이다.
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = "accentury.auth.fake-idp=true")
class GuestAccountRetentionTest extends IntegrationTest {

    private static final String POLICY_VERSION = AccenturyProperties.Auth.PRIVACY_POLICY_VERSION;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AppUserRepository users;

    @Autowired
    private GuestAccountRetention retention;

    @Autowired
    private WithdrawalService withdrawalService;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private AccenturyProperties properties;

    @Autowired
    private RefreshTokens refreshTokens;

    @Test
    void 로그인이_살아_있는_게스트는_여유가_지나도_지우지_않는다() throws Exception {
        JsonNode guest = guest();

        retention.purgeUnreachable(afterGrace());

        assertTrue(users.findActive(userId(guest)).isPresent());
        mockMvc.perform(get("/v0/users/me").header(HttpHeaders.AUTHORIZATION, bearer(guest)))
                .andExpect(status().isOk());
    }

    @Test
    void Refresh가_만료된_게스트는_탈퇴와_같이_파기되고_그_토큰은_401이다() throws Exception {
        JsonNode guest = guest();
        UUID userId = userId(guest);
        // 30일 동안 회전이 없으면 그 계정의 토큰 행이 모두 만료된다 - 그 끝 상태다.
        expireLogins(userId);

        int purged = retention.purgeUnreachable(afterGrace());

        assertTrue(purged >= 1);
        AppUser gone = users.findById(userId).orElseThrow();
        assertNotNull(gone.deletedAt());
        assertEquals("deleted:" + userId, gone.providerUserId());
        mockMvc.perform(get("/v0/users/me").header(HttpHeaders.AUTHORIZATION, bearer(guest)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void 로그아웃한_게스트는_다음_회차에_파기된다() throws Exception {
        JsonNode guest = guest();
        mockMvc.perform(post("/v0/auth/logout").header(HttpHeaders.AUTHORIZATION, bearer(guest))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("refreshToken", guest.get("refreshToken").asString()))))
                .andExpect(status().isNoContent());

        retention.purgeUnreachable(afterGrace());

        assertTrue(users.findActive(userId(guest)).isEmpty());
    }

    @Test
    void 갓_만든_게스트는_로그인이_없어도_여유_동안_지우지_않는다() throws Exception {
        JsonNode guest = guest();
        expireLogins(userId(guest));

        // 발급이 계정을 커밋하고 Refresh를 내기 전의 순간과 같은 상태다.
        retention.purgeUnreachable(Instant.now());

        assertTrue(users.findActive(userId(guest)).isPresent());
    }

    @Test
    void 소셜_계정은_로그인이_없어도_지우지_않는다() throws Exception {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("provider", "KAKAO");
        request.put("accessToken", "fake:retention-" + UUID.randomUUID());
        request.put("privacyConsent", true);
        request.put("privacyPolicyVersion", POLICY_VERSION);
        JsonNode login = objectMapper.readTree(mockMvc.perform(post("/v0/auth/login")
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        UUID userId = userId(login);
        expireLogins(userId);

        retention.purgeUnreachable(afterGrace());

        assertTrue(users.findActive(userId).isPresent(), "다시 로그인하면 되찾는 계정이다");
        assertFalse(withdrawalService.purgeGuest(userId), "잡이 아닌 호출이 소셜 계정을 넘겨도 지우지 않는다");
        assertTrue(users.findActive(userId).isPresent());
    }

    @Test
    void Refresh_저장소가_답하지_않으면_아무것도_지우지_않고_그만둔다() throws Exception {
        JsonNode guest = guest();
        expireLogins(userId(guest));
        RefreshTokens down = new RefreshTokens(jdbc, transactionTemplate, properties) {
            @Override
            public boolean hasLiveLogin(UUID userId) {
                throw new ApiException(ErrorCode.AUTH_STORE_UNAVAILABLE);
            }
        };

        int purged = new GuestAccountRetention(users, down, withdrawalService).purgeUnreachable(afterGrace());

        assertEquals(0, purged);
        assertTrue(users.findActive(userId(guest)).isPresent(), "모른다를 없다로 읽지 않는다");
    }

    /**
     * 한 계정의 파기 실패가 회차를 끝내지 않는다 (PR #69 리뷰). id 순서로 훑으므로 거기서 멈추면 그 뒤의 계정은 같은
     * 계정이 실패하는 동안 영영 검사되지 않는다.
     */
    @Test
    void 한_계정의_파기가_실패해도_나머지_계정은_파기한다() throws Exception {
        UUID failing = userId(guest());
        UUID first = userId(guest());
        UUID second = userId(guest());
        for (UUID id : new UUID[]{failing, first, second}) {
            expireLogins(id);
        }
        WithdrawalService flaky = new WithdrawalService(null, null, null, null, null, null, null, null, null, null) {
            @Override
            boolean purgeGuest(UUID userId) {
                if (userId.equals(failing)) {
                    throw new IllegalStateException("잠금 대기 초과를 흉내 낸다");
                }
                return withdrawalService.purgeGuest(userId);
            }
        };

        new GuestAccountRetention(users, refreshTokens, flaky).purgeUnreachable(afterGrace());

        // 세 계정의 id 순서는 난수라 실패하는 계정이 어디에 오든, 나머지 둘은 지워져야 한다.
        assertTrue(users.findActive(first).isEmpty());
        assertTrue(users.findActive(second).isEmpty());
        assertTrue(users.findActive(failing).isPresent(), "실패한 계정은 남고 다음 회차가 다시 본다");
    }

    private static Instant afterGrace() {
        return Instant.now().plus(GuestAccountRetention.GRACE).plusSeconds(60);
    }

    private JsonNode guest() throws Exception {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        String ip = "10." + random.nextInt(256) + "." + random.nextInt(256) + "." + random.nextInt(1, 255);
        String body = mockMvc.perform(post("/v0/auth/guest")
                        .with(request -> {
                            request.setRemoteAddr(ip);
                            return request;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("privacyConsent", true, "privacyPolicyVersion", POLICY_VERSION))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    private static UUID userId(JsonNode tokens) {
        return UUID.fromString(tokens.get("user").get("id").asString());
    }

    private static String bearer(JsonNode tokens) {
        return "Bearer " + tokens.get("accessToken").asString();
    }

    /** 그 계정의 토큰 행을 모두 만료시킨다 - 30일 동안 회전이 없었던 것과 같다. 정리 잡이 행을 지우기 전의 상태다. */
    private void expireLogins(UUID userId) {
        jdbc.sql("update refresh_token set expires_at = now() - interval '1 second' where user_id = :userId")
                .param("userId", userId)
                .update();
    }
}
