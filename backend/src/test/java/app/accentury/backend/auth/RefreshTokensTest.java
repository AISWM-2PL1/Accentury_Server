package app.accentury.backend.auth;

import app.accentury.backend.IntegrationTest;
import app.accentury.backend.common.AccenturyProperties;
import app.accentury.backend.common.ApiException;
import app.accentury.backend.common.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Refresh 토큰 저장소의 DB 규칙 (KAN-382, 명세서 §3.12, §3.13, §3.14) - 동시 회전, 만료 경계, 주인 확인, 탈퇴 폐기를 실제
 * PostgreSQL에서 본다. API로 보는 흐름은 {@code AuthApiTest}에 있다.
 */
class RefreshTokensTest extends IntegrationTest {

    private static final Duration TTL = Duration.ofDays(30);

    @Autowired
    private RefreshTokens refreshTokens;

    @Autowired
    private AppUserRepository users;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate transactionTemplate;

    /**
     * 같은 Refresh로 두 갱신이 동시에 오면 하나만 성공하고 패밀리가 폐기된다 (KAN-382 AC). 뒤의 요청은 앞의 커밋까지 행
     * 잠금을 기다렸다가 회전된 행을 보고 재사용으로 판정한다 - Redis 시절 Lua 스크립트가 보장하던 것과 같다.
     */
    @Test
    void 같은_토큰으로_동시에_두_번_갱신하면_하나만_성공하고_패밀리가_폐기된다() throws Exception {
        UUID user = newUser();
        String token = refreshTokens.issue(user);
        CountDownLatch start = new CountDownLatch(1);
        Callable<Object> attempt = () -> {
            start.await();
            try {
                return refreshTokens.rotate(token);
            } catch (ApiException e) {
                return e.code();
            }
        };
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Object> results = new ArrayList<>();
        try {
            List<Future<Object>> futures = List.of(pool.submit(attempt), pool.submit(attempt));
            start.countDown();
            for (Future<Object> future : futures) {
                results.add(future.get(10, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdown();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
        }

        List<RefreshTokens.Rotation> rotations = results.stream()
                .filter(RefreshTokens.Rotation.class::isInstance)
                .map(RefreshTokens.Rotation.class::cast)
                .toList();
        assertEquals(1, rotations.size(), results.toString());
        assertTrue(results.contains(ErrorCode.AUTH_REFRESH_REUSED), results.toString());
        ApiException late = assertThrows(ApiException.class, () -> refreshTokens.rotate(rotations.getFirst().token()));
        assertEquals(ErrorCode.AUTH_REFRESH_INVALID, late.code(), "재사용 감지가 패밀리째 지웠으므로 먼저 받은 새 토큰도 무효다");
        assertFalse(refreshTokens.hasLiveLogin(user));
    }

    /**
     * 재사용 폐기와 같은 패밀리의 정상 회전이 겹쳐도 그 회전이 만든 새 토큰이 살아남지 않는다 (KAN-382 리뷰). 패밀리 잠금이
     * 없으면 폐기의 삭제 문장이 동시에 커밋되는 새 행을 보지 못한다. 어느 쪽이 먼저든 패밀리는 통째로 사라져야 한다.
     */
    @Test
    void 재사용_폐기와_같은_패밀리의_회전이_겹쳐도_패밀리가_통째로_사라진다() throws Exception {
        for (int round = 0; round < 10; round++) {
            UUID user = newUser();
            String stale = refreshTokens.issue(user);
            String current = refreshTokens.rotate(stale).token();
            CountDownLatch start = new CountDownLatch(1);
            Callable<Object> reuse = () -> {
                start.await();
                try {
                    return refreshTokens.rotate(stale);
                } catch (ApiException e) {
                    return e.code();
                }
            };
            Callable<Object> legit = () -> {
                start.await();
                try {
                    return refreshTokens.rotate(current);
                } catch (ApiException e) {
                    return e.code();
                }
            };
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                Future<Object> reused = pool.submit(reuse);
                Future<Object> rotated = pool.submit(legit);
                start.countDown();
                assertEquals(ErrorCode.AUTH_REFRESH_REUSED, reused.get(10, TimeUnit.SECONDS));
                rotated.get(10, TimeUnit.SECONDS);
            } finally {
                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
            }

            assertEquals(0, jdbc.sql("select count(*) from refresh_token where user_id = :userId")
                    .param("userId", user).query(Integer.class).single(), "round " + round);
        }
    }

    @Test
    void 만료_시각부터는_무효이고_살아_있는_로그인으로_치지_않는다() {
        UUID user = newUser();
        Instant issuedAt = Instant.parse("2026-11-01T00:00:00Z");
        String token = at(issuedAt).issue(user);
        Instant expiresAt = issuedAt.plus(TTL);

        assertTrue(at(expiresAt.minusSeconds(1)).hasLiveLogin(user), "만료 1초 전까지는 살아 있다");
        assertFalse(at(expiresAt).hasLiveLogin(user), "만료 시각에는 정리 잡이 지우기 전이어도 없는 것으로 본다");
        ApiException e = assertThrows(ApiException.class, () -> at(expiresAt).rotate(token));
        assertEquals(ErrorCode.AUTH_REFRESH_INVALID, e.code());
    }

    @Test
    void 회전된_토큰도_원래_만료가_지나면_재사용이_아니라_무효다() {
        // Redis 시절 회전된 토큰 키가 원래 TTL로 사라지던 것과 같다 - 만료된 복사본은 "이미 쓴 토큰"이 아니라 "모르는 토큰"이다.
        UUID user = newUser();
        Instant issuedAt = Instant.parse("2026-11-01T00:00:00Z");
        String first = at(issuedAt).issue(user);
        at(issuedAt.plus(Duration.ofDays(1))).rotate(first);

        ApiException e = assertThrows(ApiException.class, () -> at(issuedAt.plus(TTL)).rotate(first));

        assertEquals(ErrorCode.AUTH_REFRESH_INVALID, e.code());
        assertTrue(at(issuedAt.plus(TTL)).hasLiveLogin(user), "회전으로 받은 새 토큰은 하루 늦게 끝나 아직 살아 있다");
    }

    @Test
    void 남의_토큰으로는_패밀리를_폐기하지_못한다() {
        UUID owner = newUser();
        UUID other = newUser();
        String token = refreshTokens.issue(owner);

        assertFalse(refreshTokens.revokeFamily(token, other));
        assertTrue(refreshTokens.hasLiveLogin(owner));
        assertTrue(refreshTokens.revokeFamily(token, owner));
        assertFalse(refreshTokens.hasLiveLogin(owner));
        assertFalse(refreshTokens.revokeFamily(token, null), "이미 지운 토큰은 모르는 토큰이다");
    }

    @Test
    void 탈퇴_폐기는_모든_기기의_로그인을_지우고_패밀리_수를_센다() {
        UUID user = newUser();
        String deviceA = refreshTokens.issue(user);
        refreshTokens.issue(user);
        refreshTokens.rotate(deviceA);    // 기기 A의 패밀리는 회전된 행과 새 행 두 행이다.

        assertEquals(2, refreshTokens.revokeAll(user));

        assertFalse(refreshTokens.hasLiveLogin(user));
        assertEquals(0, refreshTokens.revokeAll(user));
    }

    private RefreshTokens at(Instant now) {
        return new RefreshTokens(jdbc, transactionTemplate, TTL, Clock.fixed(now, ZoneOffset.UTC));
    }

    private UUID newUser() {
        return users.saveAndFlush(AppUser.guest(AccenturyProperties.Auth.PRIVACY_POLICY_VERSION, Instant.now())).id();
    }
}
