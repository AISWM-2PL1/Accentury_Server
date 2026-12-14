package app.accentury.backend.auth;

import app.accentury.backend.common.ApiException;
import app.accentury.backend.common.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 토큰 저장소(DB)에 닿지 못할 때 (KAN-223 AC 8, KAN-382) - 로그인, 게스트 발급, refresh는 503
 * {@code AUTH_STORE_UNAVAILABLE}이어야 한다. 401이면 앱이 로그아웃해 잠깐의 장애가 로그인을 지운다 (두 앱 모두 refresh가 401일
 * 때만 로그아웃한다).
 * <p>
 * 아무도 듣지 않는 포트를 가리키는 DataSource로 만든다 - 연결이 곧바로 거절된다. 2026-12 전에는 Redis만 내리고 DB는 살린
 * API 테스트였지만, 이제 토큰과 응시가 같은 DB라 "저장소만 죽은" 상태가 없다.
 */
class AuthStoreFailureTest {

    private static final DriverManagerDataSource DOWN =
            new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:1/accentury", "postgres", "unused");

    private final JdbcClient jdbc = JdbcClient.create(DOWN);
    private final RefreshTokens refreshTokens = new RefreshTokens(jdbc,
            new TransactionTemplate(new DataSourceTransactionManager(DOWN)), Duration.ofDays(30), Clock.systemUTC());

    @Test
    void 발급은_503이다() {
        assertUnavailable(() -> refreshTokens.issue(UUID.randomUUID()));
    }

    @Test
    void refresh는_트랜잭션을_열지_못해도_503이다() {
        assertUnavailable(() -> refreshTokens.rotate(RefreshTokens.newToken()));
    }

    @Test
    void 로그아웃과_탈퇴의_폐기는_503이다() {
        assertUnavailable(() -> refreshTokens.revokeFamily(RefreshTokens.newToken(), null));
        assertUnavailable(() -> refreshTokens.revokeAll(UUID.randomUUID()));
    }

    /** 게스트 계정 정리는 이 503을 "모른다"로 읽고 그 회차를 그만둔다 ({@link GuestAccountRetention}). */
    @Test
    void 살아_있는_로그인_조회는_없다가_아니라_503이다() {
        assertUnavailable(() -> refreshTokens.hasLiveLogin(UUID.randomUUID()));
    }

    /** 게스트 발급(KAN-329)은 하루 상한을 세지 못하면 계정을 만들지 않는다. */
    @Test
    void 게스트_발급_상한을_세지_못하면_503이다() {
        GuestQuota quota = new GuestQuota(jdbc, Clock.systemUTC(), new byte[32]);

        assertUnavailable(() -> quota.acquire("203.0.113.9"));
    }

    private static void assertUnavailable(Runnable call) {
        ApiException e = assertThrows(ApiException.class, call::run);
        assertEquals(ErrorCode.AUTH_STORE_UNAVAILABLE, e.code());
    }
}
