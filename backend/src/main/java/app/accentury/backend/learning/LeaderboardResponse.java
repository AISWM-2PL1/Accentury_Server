package app.accentury.backend.learning;

import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * {@code GET /v0/learning/leaderboard}의 200 응답 (KAN-387, 명세서 §3.23) - 학습 점수 총점으로 세운 전국 순위.
 * <p>
 * 계정을 가리키는 값은 싣지 않는다 - 계정 id, 이메일, 이름, 로그인 닉네임, 프로필 이미지, 출신 지역이 어느 줄에도 없다.
 * 이름은 서버가 지은 별명뿐이다 ({@link LeaderboardAliases}).
 *
 * @param participantCount 점수가 있는 계정 수 - 순위의 분모다
 * @param entries          상위 {@link Leaderboard#TOP}명 - 순위 오름차순
 * @param me               부른 계정 - 100위 밖이어도 준다
 */
public record LeaderboardResponse(int participantCount, List<Entry> entries, Me me) {

    /**
     * 순위표 한 줄.
     *
     * @param rank   순위 (1부터) - 동점도 먼저 닿은 순으로 갈라 겹치지 않는다
     * @param points 학습 점수 총점
     * @param me     이 줄이 부른 계정인가
     */
    public record Entry(int rank, String alias, int points, boolean me) {
    }

    /**
     * 부른 계정.
     *
     * @param rank   순위 - 점수가 없으면 null이다 (순위표에 없다)
     * @param points 학습 점수 총점 - 없으면 0
     */
    public record Me(@Nullable Integer rank, String alias, int points) {
    }
}
