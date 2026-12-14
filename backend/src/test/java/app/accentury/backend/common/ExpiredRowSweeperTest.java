package app.accentury.backend.common;

import app.accentury.backend.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 만료 행 정리 (KAN-382) - 세 표에서 만료 시각이 지난 행만 지운다. 경계는 {@code expires_at <= now}다: 읽는 쪽이
 * {@code expires_at > now}만 살아 있는 것으로 보므로, 만료 시각과 같은 행은 이미 없는 것이다.
 */
class ExpiredRowSweeperTest extends IntegrationTest {

    private static final Instant NOW = Instant.parse("2026-12-15T00:00:00Z");

    @Autowired
    private JdbcClient jdbc;

    @Test
    void 만료가_지난_행만_세_표에서_지운다() {
        UUID user = insertUser();
        insertToken(user, NOW.minusSeconds(1));
        insertToken(user, NOW);
        insertToken(user, NOW.plusSeconds(1));
        insertGuestQuota(LocalDate.parse("2026-12-13"), NOW.minusSeconds(60));
        insertGuestQuota(LocalDate.parse("2026-12-14"), NOW.plusSeconds(60));
        insertTranslationQuota(user, LocalDate.parse("2026-12-13"), NOW.minusSeconds(60));
        insertTranslationQuota(user, LocalDate.parse("2026-12-14"), NOW.plusSeconds(60));

        new ExpiredRowSweeper(jdbc, Clock.fixed(NOW, ZoneOffset.UTC)).sweep();

        assertEquals(1, count("refresh_token"), "만료 시각이 지난 행과 같은 행을 지우고 남은 하나만 있다");
        assertEquals(1, count("guest_issue_quota"));
        assertEquals(1, count("translation_quota"));
    }

    private UUID insertUser() {
        UUID id = UUID.randomUUID();
        Timestamp now = Timestamp.from(NOW);
        jdbc.sql("""
                        insert into app_user (id, provider, provider_user_id, privacy_consent_at, privacy_policy_version,
                                              created_at, updated_at)
                        values (:id, 'GUEST', :subject, :now, :version, :now, :now)
                        """)
                .param("id", id)
                .param("subject", "guest:" + id)
                .param("now", now)
                .param("version", AccenturyProperties.Auth.PRIVACY_POLICY_VERSION)
                .update();
        return id;
    }

    private void insertToken(UUID user, Instant expiresAt) {
        jdbc.sql("""
                        insert into refresh_token (token_hash, user_id, family_id, rotated_at, expires_at, created_at)
                        values (:hash, :user, :family, null, :expiresAt, :createdAt)
                        """)
                .param("hash", UUID.randomUUID().toString().replace("-", "") + "0".repeat(32))
                .param("user", user)
                .param("family", UUID.randomUUID())
                .param("expiresAt", Timestamp.from(expiresAt))
                .param("createdAt", Timestamp.from(NOW.minusSeconds(3600)))
                .update();
    }

    private void insertGuestQuota(LocalDate day, Instant expiresAt) {
        jdbc.sql("insert into guest_issue_quota (bucket, day, used, expires_at) values (:bucket, :day, 1, :expiresAt)")
                .param("bucket", "b".repeat(64))
                .param("day", day)
                .param("expiresAt", Timestamp.from(expiresAt))
                .update();
    }

    private void insertTranslationQuota(UUID user, LocalDate day, Instant expiresAt) {
        jdbc.sql("""
                        insert into translation_quota (user_id, day, used, calls, expires_at)
                        values (:user, :day, 1, 1, :expiresAt)
                        """)
                .param("user", user)
                .param("day", day)
                .param("expiresAt", Timestamp.from(expiresAt))
                .update();
    }

    private int count(String table) {
        return jdbc.sql("select count(*) from " + table).query(Integer.class).single();
    }
}
