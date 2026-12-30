package app.accentury.backend.learning;

import app.accentury.backend.auth.AppUser;
import app.accentury.backend.auth.AuthenticatedUser;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 전국 순위 API (KAN-387, 명세서 §3.23) - 전부 계정 Access 토큰 필수다 ({@link AuthenticatedUser}, 없으면 401). 게스트
 * 계정은 403 {@code AUTH_GUEST_NOT_ALLOWED}다 - 학습을 하지 않는 계정이라 순위가 없다.
 * <p>
 * 두 경로는 계정당 분당 요청을 한 통으로 센다 (§2.5 {@code LEADERBOARD}). 응답은 계정마다, 순간마다 달라지므로 캐시하지 않는다.
 */
@RestController
@RequestMapping("/v0/learning/leaderboard")
class LeaderboardController {

    private final Leaderboard leaderboard;

    LeaderboardController(Leaderboard leaderboard) {
        this.leaderboard = leaderboard;
    }

    /** 순위표 - 상위 100명과 내 순위, 참여 인원. 200 / 401 / 403 / 429 {@code RATE_LIMITED}. */
    @GetMapping
    ResponseEntity<LeaderboardResponse> view(@AuthenticatedUser AppUser user) {
        return noStore(leaderboard.view(user));
    }

    /**
     * 별명 다시 뽑기 - 본문이 없다. 200 / 401 / 403 / 429 {@code LEARNING_ALIAS_LIMIT_EXCEEDED}(하루 한도) /
     * 429 {@code RATE_LIMITED}.
     */
    @PostMapping("/alias")
    ResponseEntity<LeaderboardAliasResponse> rerollAlias(@AuthenticatedUser AppUser user) {
        return noStore(leaderboard.rerollAlias(user));
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
