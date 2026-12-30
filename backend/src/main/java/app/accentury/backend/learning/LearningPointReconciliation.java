package app.accentury.backend.learning;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * 학습 점수의 전체 대조 - 소급과 누락 복구 (KAN-386, 명세서 §3.20 학습 점수, 2026-12-30 결정).
 * <p>
 * 현재 발행본에 완료 기록이 있는 모든 계정의 적립을 시도 기록에 맞춘다 ({@link LearningPoints#settle}과 같은 계산). 맡는 일은
 * 둘이다. 이 기능이 나가기 전에 마친 기록을 첫 실행에서 날짜별로 적립하고, 완료 커밋 뒤의 적립이 실패한 계정(태스크 종료,
 * DB 오류)을 다음 실행에서 채운다. 다시 계산해 맞추는 것이라 여러 번 돌려도 결과가 같고, 태스크가 여럿이어도 계정 행 잠금이 줄
 * 세운다. 새 API를 두지 않고 스스로 돈다 - 배포만으로 소급이 끝난다.
 * <p>
 * 끝에 총점은 있는데 순위표 별명이 없는 계정을 찾아 별명을 만든다 (KAN-387, {@link LeaderboardAliases#fillMissing}). 적립이
 * 별명과 같은 트랜잭션에서 쓰이므로 평소에는 할 일이 없고, 어긋난 계정이 순위표에서 계속 빠져 있지 않게 하는 안전망이다.
 * <p>
 * 계정 하나의 실패는 그 계정만 건너뛴다 - 여기서 멈추면 같은 계정이 계속 실패하는 동안 그 뒤의 계정이 영영 맞춰지지 않는다.
 * 그 계정은 다음 실행이나 그 계정의 다음 완료, 구간 요약 조회가 다시 본다.
 */
@Component
class LearningPointReconciliation {

    private static final Logger log = LoggerFactory.getLogger(LearningPointReconciliation.class);

    private final LearningPoints points;
    private final LeaderboardAliases aliases;

    LearningPointReconciliation(LearningPoints points, LeaderboardAliases aliases) {
        this.points = points;
        this.aliases = aliases;
    }

    /**
     * 기동 3분 뒤 한 번, 그 뒤 하루 한 번. 기동 직후가 아닌 것은 첫 요청들과 겹치지 않게 하려는 것이고, 다른 정리 잡
     * (5분, 7분, 10분 등)과도 시작 시점이 어긋난다. 배포 때마다 다시 뜨므로 실제로는 하루보다 자주 돈다.
     */
    @Scheduled(initialDelay = 3, fixedDelay = 24 * 60, timeUnit = TimeUnit.MINUTES)
    void reconcile() {
        reconcileAll();
    }

    /**
     * @return 이번에 적립을 맞춘 계정 수
     */
    int reconcileAll() {
        List<UUID> learners = points.learners();
        int changed = 0;
        int failed = 0;
        for (UUID userId : learners) {
            try {
                if (points.reconcile(userId).changed()) {
                    changed++;
                }
            } catch (RuntimeException e) {
                failed++;
                log.warn("학습 점수 대조 실패 - 다음 계정으로 넘어간다 userId={} ({})", userId,
                        e.getClass().getSimpleName());
            }
        }
        if (changed > 0 || failed > 0) {
            log.info("학습 점수 대조 - 완료 기록이 있는 계정 {}개 가운데 {}개의 적립을 맞췄다 (실패 {}개)",
                    learners.size(), changed, failed);
        }
        fillMissingAliases();
        return changed;
    }

    /** 별명 채우기의 실패는 대조의 결과를 바꾸지 않는다 - 다음 실행이 다시 본다. */
    private void fillMissingAliases() {
        try {
            int filled = aliases.fillMissing();
            if (filled > 0) {
                log.info("순위표 별명 채움 - 총점은 있는데 별명이 없던 계정 {}개", filled);
            }
        } catch (RuntimeException e) {
            log.warn("순위표 별명 채우기 실패 ({})", e.getClass().getSimpleName());
        }
    }
}
