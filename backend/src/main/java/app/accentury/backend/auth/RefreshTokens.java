package app.accentury.backend.auth;

import app.accentury.backend.common.AccenturyProperties;
import app.accentury.backend.common.ApiException;
import app.accentury.backend.common.ErrorCode;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Refresh 토큰 = 불투명 난수 + DB 회전 저장소 (KAN-223, KAN-382, 명세서 §2.1, §3.12, §3.13).
 * <p>
 * 원문({@code rt_} + base64url 256bit)은 클라이언트만 갖고 서버는 SHA-256 해시만 둔다 - 세션 토큰
 * ({@code SessionTokens})과 같은 규칙이다. 접두사 {@code rt_}는 로그 마스킹이 원문을 알아보는 표지이기도 하다.
 *
 * <h4>저장 ({@code refresh_token} 표, V23)</h4>
 * 토큰 하나가 한 행이다 - 해시, 계정, 패밀리(한 로그인에서 회전으로 이어진 묶음), 회전 시각, 만료 시각(발급 뒤 30일).
 * 회전된 토큰은 지우지 않고 {@code rotated_at}만 찍어 원래 만료까지 남긴다 - 남겨야 같은 토큰이 다시 왔을 때
 * "모르는 토큰"(만료)과 "이미 쓴 토큰"(복사본이 있다)을 가를 수 있다. 만료가 지난 행은 없는 것으로 읽고,
 * {@code ExpiredRowSweeper}가 10분마다 지운다. 2026-12 전까지는 Redis 키 셋(rt, rtfam, rtuser)이었다 (KAN-382).
 * <p>
 * 한 계정의 살아 있는 로그인은 그 계정의 만료되지 않은 행이다. 발급과 회전이 30일 뒤에 끝나는 새 행을 만들고, 로그아웃,
 * 재사용 폐기, 탈퇴는 행을 지운다. 회전된 행은 그 패밀리의 새 행보다 먼저 끝나므로 판정을 바꾸지 않는다.
 *
 * <h4>원자성</h4>
 * 패밀리를 바꾸는 일(회전, 재사용 폐기, 로그아웃, 탈퇴)은 트랜잭션 처음에 그 패밀리의 advisory 잠금을 잡아 패밀리 단위로
 * 차례를 선다 ({@link #lockFamily}). Redis 시절 Lua 스크립트 하나가 하던 보장이다. 같은 토큰으로 두 refresh가 동시에 오면
 * 뒤의 것이 앞의 커밋까지 기다렸다가 회전된 행을 보고 재사용으로 판정해 패밀리를 지운다 - 클라이언트가 refresh를 직렬화해야
 * 하는 이유다 (§3.12, KAN-224). 앞의 것이 패밀리를 지웠으면 뒤의 것은 행을 찾지 못해 무효다.
 *
 * <h4>장애</h4>
 * DB 호출이 실패하면 503 {@code AUTH_STORE_UNAVAILABLE}이다. 앱은 refresh가 401일 때만 로그아웃하므로 잠깐의 장애가
 * 로그인을 지우지 않는다.
 */
@Component
public class RefreshTokens {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokens.class);

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();

    /** 토큰 난수 길이 - 256bit (세션 토큰과 같다). */
    private static final int TOKEN_BYTES = 32;

    static final String PREFIX = "rt_";

    /** 원문 형식 - {@code rt_} + base64url 43자. 형식부터 틀리면 DB에 묻지 않는다. */
    private static final Pattern FORMAT = Pattern.compile("rt_[A-Za-z0-9_-]{43}");

    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final Duration ttl;
    private final Clock clock;

    @Autowired
    RefreshTokens(JdbcClient jdbc, TransactionTemplate transactions, AccenturyProperties properties) {
        this(jdbc, transactions, properties.auth().refreshTokenTtl(), Clock.systemUTC());
    }

    /** 테스트가 시각을 고정하는 자리 - 만료 경계는 고정 시계여야 단언할 수 있다. */
    RefreshTokens(JdbcClient jdbc, TransactionTemplate transactions, Duration ttl, Clock clock) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.ttl = ttl;
        this.clock = clock;
    }

    /** 새 로그인 = 새 패밀리의 첫 토큰. 원문을 돌려준다 - 원문은 이 반환값 말고 어디에도 없다. */
    public String issue(UUID userId) {
        String token = newToken();
        Instant now = clock.instant();
        call(() -> insert(hash(token), userId, UUID.randomUUID(), now));
        return token;
    }

    /**
     * 회전 결과.
     *
     * @param userId 토큰의 주인 (REUSED와 OK일 때)
     * @param token  새 Refresh 원문 (OK일 때)
     */
    public record Rotation(UUID userId, String token) {
    }

    /**
     * 낸 토큰에 회전 시각을 찍고 같은 패밀리의 새 토큰을 준다 (§3.12).
     *
     * @throws ApiException 401 {@code AUTH_REFRESH_INVALID} - 형식이 틀리거나, 없거나, 만료됐다<br>
     *                      401 {@code AUTH_REFRESH_REUSED} - 이미 회전된 토큰이다. 패밀리 전체를 이미 지웠다<br>
     *                      503 {@code AUTH_STORE_UNAVAILABLE} - DB 장애
     */
    public Rotation rotate(String presented) {
        if (!FORMAT.matcher(presented).matches()) {
            throw new ApiException(ErrorCode.AUTH_REFRESH_INVALID);
        }
        String fresh = newToken();
        Outcome outcome = call(() -> transactions.execute(status -> rotateLocked(hash(presented), hash(fresh))));
        if (outcome == null || outcome.userId() == null) {
            throw new ApiException(ErrorCode.AUTH_REFRESH_INVALID);
        }
        if (outcome.reused()) {
            // 사용자 id만 남긴다 - 토큰 해시도 남기지 않는다. 탈취 의심이라 운영자가 볼 수 있게 warn이다.
            log.warn("Refresh 재사용 감지 - 토큰 패밀리 전체 폐기 userId={}", outcome.userId());
            throw new ApiException(ErrorCode.AUTH_REFRESH_REUSED);
        }
        return new Rotation(outcome.userId(), fresh);
    }

    /** 회전 판정. {@code userId}가 null이면 무효, {@code reused}면 재사용이다. */
    private record Outcome(@Nullable UUID userId, boolean reused) {

        static final Outcome INVALID = new Outcome(null, false);
    }

    private record Held(UUID userId, UUID familyId, boolean rotated) {
    }

    private Outcome rotateLocked(String presentedHash, String freshHash) {
        Instant now = clock.instant();
        Optional<UUID> family = familyOf(presentedHash, now, null);
        if (family.isEmpty()) {
            return Outcome.INVALID;
        }
        lockFamily(family.get());
        // 잠금을 기다리는 사이 앞 트랜잭션이 이 토큰을 회전했거나 패밀리를 지웠을 수 있어 다시 읽는다.
        Optional<Held> held = jdbc.sql("""
                        select user_id, family_id, rotated_at is not null as rotated
                        from refresh_token
                        where token_hash = :hash and expires_at > :now
                        for update
                        """)
                .param("hash", presentedHash)
                .param("now", Timestamp.from(now))
                .query((rs, row) -> new Held(rs.getObject("user_id", UUID.class),
                        rs.getObject("family_id", UUID.class), rs.getBoolean("rotated")))
                .optional();
        if (held.isEmpty()) {
            return Outcome.INVALID;
        }
        Held token = held.get();
        if (token.rotated()) {
            jdbc.sql("delete from refresh_token where family_id = :familyId")
                    .param("familyId", token.familyId())
                    .update();
            return new Outcome(token.userId(), true);
        }
        jdbc.sql("update refresh_token set rotated_at = :now where token_hash = :hash")
                .param("now", Timestamp.from(now))
                .param("hash", presentedHash)
                .update();
        insert(freshHash, token.userId(), token.familyId(), now);
        return new Outcome(token.userId(), false);
    }

    private int insert(String hash, UUID userId, UUID familyId, Instant now) {
        return jdbc.sql("""
                        insert into refresh_token (token_hash, user_id, family_id, rotated_at, expires_at, created_at)
                        values (:hash, :userId, :familyId, null, :expiresAt, :now)
                        """)
                .param("hash", hash)
                .param("userId", userId)
                .param("familyId", familyId)
                .param("expiresAt", Timestamp.from(now.plus(ttl)))
                .param("now", Timestamp.from(now))
                .update();
    }

    /**
     * 토큰이 속한 패밀리를 통째로 폐기한다 - 로그아웃(§3.13)과, 회전 직후 계정이 사라진 것을 알았을 때 쓴다.
     *
     * @param ownerId 이 사용자의 토큰일 때만 지운다. null이면 주인을 묻지 않는다.
     * @return 폐기했는가 - 모르는 토큰이나 남의 토큰이면 false
     */
    public boolean revokeFamily(String presented, @Nullable UUID ownerId) {
        if (!FORMAT.matcher(presented).matches()) {
            return false;
        }
        Boolean revoked = call(() -> transactions.execute(status -> {
            Optional<UUID> family = familyOf(hash(presented), clock.instant(), ownerId);
            if (family.isEmpty()) {
                return false;
            }
            lockFamily(family.get());
            // 잠금 뒤의 새 문장이라, 잠금을 기다리는 사이 커밋된 회전의 새 행까지 함께 지운다.
            return jdbc.sql("delete from refresh_token where family_id = :familyId")
                    .param("familyId", family.get())
                    .update() > 0;
        }));
        return Boolean.TRUE.equals(revoked);
    }

    /**
     * 그 사용자의 모든 기기의 로그인을 폐기한다 - 탈퇴(§3.14)가 쓴다.
     *
     * @return 폐기한 패밀리 수
     * @throws ApiException 503 {@code AUTH_STORE_UNAVAILABLE} - DB 장애
     */
    public long revokeAll(UUID userId) {
        Long families = call(() -> transactions.execute(status -> {
            // 패밀리 잠금을 늘 같은 순서로 잡는다 - 여러 잠금을 쥐는 것은 이 경로뿐이라 순서만 지키면 교착이 없다.
            List<UUID> ids = jdbc.sql("select distinct family_id from refresh_token where user_id = :userId order by family_id")
                    .param("userId", userId)
                    .query(UUID.class)
                    .list();
            ids.forEach(this::lockFamily);
            jdbc.sql("delete from refresh_token where user_id = :userId")
                    .param("userId", userId)
                    .update();
            return (long) ids.size();
        }));
        return families != null ? families : 0L;
    }

    /**
     * 그 사용자에게 살아 있는 로그인이 하나라도 있는가 - 만료되지 않은 행이 있는지로 답한다. 게스트 계정
     * 정리({@link GuestAccountRetention}, KAN-329)가 쓴다.
     *
     * @throws ApiException 503 {@code AUTH_STORE_UNAVAILABLE} - DB 장애. 호출 쪽은 이것을 "없다"로 읽으면 안 된다.
     */
    public boolean hasLiveLogin(UUID userId) {
        Instant now = clock.instant();
        return Boolean.TRUE.equals(call(() -> jdbc.sql("""
                        select exists (select 1 from refresh_token where user_id = :userId and expires_at > :now)
                        """)
                .param("userId", userId)
                .param("now", Timestamp.from(now))
                .query(Boolean.class)
                .single()));
    }

    /** 만료되지 않은 그 토큰의 패밀리. {@code ownerId}가 있으면 그 계정의 토큰일 때만 찾는다. */
    private Optional<UUID> familyOf(String hash, Instant now, @Nullable UUID ownerId) {
        if (ownerId == null) {
            return jdbc.sql("select family_id from refresh_token where token_hash = :hash and expires_at > :now")
                    .param("hash", hash)
                    .param("now", Timestamp.from(now))
                    .query(UUID.class)
                    .optional();
        }
        return jdbc.sql("""
                        select family_id from refresh_token
                        where token_hash = :hash and expires_at > :now and user_id = :ownerId
                        """)
                .param("hash", hash)
                .param("now", Timestamp.from(now))
                .param("ownerId", ownerId)
                .query(UUID.class)
                .optional();
    }

    /**
     * 패밀리 단위 잠금 - 트랜잭션이 끝날 때 풀린다 (PostgreSQL advisory 잠금, 키는 패밀리 id의 64비트 접기). 토큰 행만 잠그면
     * 재사용 폐기나 로그아웃의 삭제가 같은 순간 커밋되는 다른 토큰의 회전이 만든 새 행을 보지 못해 살려 두고(문장 시작 시점의
     * 스냅샷), 같은 패밀리의 서로 다른 행을 쥔 두 삭제가 교착에 빠질 수 있다 (KAN-382 리뷰). 키가 다른 패밀리와 겹치면 기다림이
     * 조금 늘 뿐이다.
     */
    private void lockFamily(UUID familyId) {
        jdbc.sql("select pg_advisory_xact_lock(:key)")
                .param("key", familyId.getMostSignificantBits() ^ familyId.getLeastSignificantBits())
                .query((rs, row) -> Boolean.TRUE)
                .single();
    }

    private static <T> T call(Supplier<T> storeCall) {
        try {
            return storeCall.get();
        } catch (DataAccessException | TransactionException e) {
            // 연결 실패, 시간 초과, 제약 위반이 전부 여기로 온다. 트랜잭션을 열지 못한 실패는 TransactionException이다.
            log.error("Refresh 저장소(DB) 호출 실패 - {}", e.getClass().getSimpleName());
            throw new ApiException(ErrorCode.AUTH_STORE_UNAVAILABLE);
        }
    }

    static String newToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        RANDOM.nextBytes(bytes);
        return PREFIX + BASE64_URL.encodeToString(bytes);
    }

    /** 저장과 조회용 SHA-256 해시 (hex 64자). */
    static String hash(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256을 지원하지 않는 JVM", e);
        }
    }
}
