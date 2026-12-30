package app.accentury.backend.learning;

/**
 * {@code POST /v0/learning/leaderboard/alias}의 200 응답 (KAN-387, 명세서 §3.23) - 다시 뽑은 별명.
 *
 * @param alias 새 별명 - 직전 별명과 다르다
 */
public record LeaderboardAliasResponse(String alias) {
}
