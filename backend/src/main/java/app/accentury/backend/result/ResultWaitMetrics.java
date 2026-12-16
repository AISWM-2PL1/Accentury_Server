package app.accentury.backend.result;

import app.accentury.backend.observability.ServiceMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 결과 화면 대기 시간 지표 (KAN-284, {@link ServiceMetrics#RESULT_WAIT}).
 * <p>
 * 시작은 세션의 첫 {@code /complete} 호출이고({@code test_session.complete_requested_at}), 끝은 READY를 돌려준 호출이다.
 * 대기 화면이 {@code pollAfterMs}마다 다시 부르므로 값에 폴링 간격이 들어간다 - 서버가 준비된 시각이 아니라 사용자가
 * 기다린 시간을 재는 것이 의도다. 혼잡 시 간격이 최대 60초까지 늘어나므로(KAN-272) 그만큼 길게 나온다.
 * <p>
 * 태그는 없다. 만료로 끊긴 대기는 세지 않는다 - {@code analysis.duration}이 성공 건만 세는 것과 같은 이유로, 끝나지
 * 않은 대기를 섞으면 "결과를 받기까지 얼마나 걸리나"를 이 값으로 읽을 수 없다.
 * <p>
 * 주 레지스트리(배포에서는 CloudWatch)에는 경보 {@code result-wait-high}가 읽는 백분위 게이지
 * ({@code accentury.result.wait.percentile}, phi 0.95)만 건다 (KAN-381). Timer는 내보내지 않는 전용 레지스트리에 둔다 -
 * 주 레지스트리에 두면 읽는 경보가 없는 avg, count, max, sum 4개가 커스텀 지표로 함께 올라간다
 * ({@link ServiceMetrics#unexportedTimerRegistry}).
 */
@Component
public class ResultWaitMetrics {

    private final Timer wait;

    ResultWaitMetrics(MeterRegistry meterRegistry) {
        this.wait = ServiceMetrics.latencyTimer(ServiceMetrics.RESULT_WAIT,
                        "첫 /complete부터 READY까지 - 결과 화면 체감 대기 (KAN-284)")
                .register(ServiceMetrics.unexportedTimerRegistry());
        ServiceMetrics.registerPercentiles(wait, meterRegistry);
    }

    /** 패키지 공개 - 테스트가 기록 건수와 합을 본다. 주 레지스트리에는 이 Timer가 없다. */
    Timer timer() {
        return wait;
    }

    /** 세션 1건의 대기가 READY로 끝났다 - 세션당 한 번만 부른다. */
    void recordReady(Duration waited) {
        wait.record(waited);
    }
}
