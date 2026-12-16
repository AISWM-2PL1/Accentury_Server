package app.accentury.backend.result;

import app.accentury.backend.observability.ServiceMetrics;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 결과 대기 지표가 주 레지스트리에 백분위 게이지만 남기는지 본다 (KAN-381).
 * <p>
 * 경보 {@code result-wait-high}는 CloudWatch의 {@code accentury.result.wait.percentile.value}(차원 phi 0.95)를 밀리초로
 * 읽는다. Timer를 전용 레지스트리로 옮겨도 그 이름, 차원, 값의 단위가 그대로여야 경보가 같은 지표를 같은 기준으로 본다.
 */
class ResultWaitMetricsTest {

    @Test
    void 주_레지스트리에는_백분위_게이지만_있고_Timer는_없다() {
        SimpleMeterRegistry main = new SimpleMeterRegistry();
        new ResultWaitMetrics(main);

        assertNull(main.find(ServiceMetrics.RESULT_WAIT).timer(), "Timer가 주 레지스트리에 있으면 avg, count, max, sum이 내보내진다");
        assertNotNull(main.find(ServiceMetrics.RESULT_WAIT + ".percentile").tag("phi", "0.95").gauge(),
                "경보가 읽는 백분위 게이지가 없다");
    }

    @Test
    void 백분위_게이지는_밀리초로_읽힌다() {
        SimpleMeterRegistry main = new SimpleMeterRegistry();
        ResultWaitMetrics metrics = new ResultWaitMetrics(main);

        metrics.recordReady(Duration.ofMillis(1500));

        Gauge p95 = main.get(ServiceMetrics.RESULT_WAIT + ".percentile").tag("phi", "0.95").gauge();
        // CloudWatch 레지스트리의 기준 단위가 밀리초라 옮기기 전에도 이 값이었다. 초였다면 1.5 근처가 나온다.
        // 백분위는 히스토그램 근사라(정밀도 1자리) 범위로 본다.
        assertTrue(p95.value() > 1000 && p95.value() < 2000, "p95 = " + p95.value() + " - 밀리초가 아니다");
        assertEquals("milliseconds", p95.getId().getBaseUnit());
        assertEquals(1, metrics.timer().count());
        assertEquals(1500, metrics.timer().totalTime(TimeUnit.MILLISECONDS), 0.001);
    }
}
