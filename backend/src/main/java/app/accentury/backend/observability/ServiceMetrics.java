package app.accentury.backend.observability;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.distribution.HistogramGauges;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * 내보내는 서비스 지표의 이름 한 곳 (KAN-38).
 * <p>
 * 미터 등록은 값이 나는 자리에서 한다 - 회로 상태는 {@code AnalysisDispatchConfig}, 임시파일
 * 잔존은 {@code VoiceTempSweeper}, HTTP는 {@link HttpMetrics}처럼. 이름만 여기 모으는 이유는
 * 소비처가 코드 밖에 있기 때문이다: CloudWatch 경보(infra/modules/monitoring)가 문자열로 이
 * 이름들을 적어 두므로, 이름을 바꾸면 경보가 조용히 결측으로 빠진다. 여기 상수를 고칠 때
 * Terraform 쪽도 같이 고친다는 규약이 그 조용한 실패를 막는 장치다.
 *
 * <h4>CloudWatch로 나가는 이름은 일부뿐이다</h4>
 * 배포에서 CloudWatch로 올라가는 것은 {@code CloudWatchMetricsConfig.EXPORTED}에 있는 이름(경보가
 * 읽는 것)뿐이다 (KAN-371). 나머지 이름도 미터는 그대로 등록되고 값도 세지만 배포에서는 내보내지
 * 않는다. 다시 보고 싶은 지표가 생기면 그 목록에 더하고, 요금은 아래 "지표를 늘릴 때의 비용"으로 센다.
 *
 * <h4>CloudWatch에 실리는 이름</h4>
 * Micrometer의 CloudWatch 레지스트리가 미터 종류마다 접미사를 붙인다 (1.17.0 확인) - 경보는
 * <b>접미사가 붙은 이름</b>을 적어야 한다:
 * <ul>
 *   <li>Gauge -&gt; {@code <이름>.value}</li>
 *   <li>Counter -&gt; {@code <이름>.count}</li>
 *   <li>Timer -&gt; {@code <이름>.sum}, {@code .count}, {@code .avg}, {@code .max} (단위 ms)</li>
 * </ul>
 * <b>백분위는 레지스트리가 내보내지 않는다.</b> Timer의 스냅샷에는 있어도 CloudWatch 쪽 코드가
 * sum, count, avg, max만 쓴다. CloudWatch가 자기 쪽에서 p95를 계산하게 하려면 관측값이 낱개로
 * 올라가야 하는데 레지스트리는 분당 집계값 하나만 올리므로, {@code p95(avg)}는 "분당 평균들의
 * p95"라서 지연 P95가 아니다. 그래서 {@link #registerPercentiles}가 백분위를 게이지로 따로
 * 등록한다 - 이름은 {@code <이름>.percentile.value}, 차원은 {@code phi}다.
 *
 * <h4>지표를 늘릴 때의 비용</h4>
 * CloudWatch 커스텀 지표는 <b>이름 x 차원 조합</b>마다 월 0.30달러다. 태그 하나를 늘리면 값의
 * 가짓수만큼 곱해지므로, 여기 있는 태그는 전부 값이 다섯 이하로 닫혀 있다 - 세션 ID나 IP,
 * 문항 ID처럼 열린 값은 태그로 쓰지 않는다 (그러면 요금이 트래픽에 비례한다).
 */
public final class ServiceMetrics {

    // ---- AI 회로 (AnalysisDispatchConfig) ----

    /** AI 회로 차단기 상태 (KAN-36) - 0 닫힘, 1 반열림, 2 열림. 경보 {@code ai-circuit-open}이 읽는다. */
    public static final String AI_CIRCUIT_STATE = "accentury.ai.circuit.state";

    // ---- HTTP (HttpMetrics) ----

    /** 전 요청의 처리 시간과 건수. 지연 P95와 오류율의 분모다. */
    public static final String HTTP_REQUESTS = "accentury.http.requests";

    /** 오류 응답 수 - 태그 {@code status}는 {@code 4xx}, {@code 5xx}. */
    public static final String HTTP_ERRORS = "accentury.http.errors";

    /**
     * 폴링 경로의 요청 수 - 태그 {@code endpoint}는 {@code analyses}, {@code complete}.
     * KAN-24 재검토 트리거 "전체 요청의 30% 초과"는 이 값을 {@link #HTTP_REQUESTS}로 나눈 비율이다.
     */
    public static final String HTTP_POLLING = "accentury.http.polling";

    /**
     * 429로 끊긴 요청 수 (KAN-28의 제한 5축) - 태그는 둘이다.
     * {@code axis}가 {@code ip}인지 {@code session}인지로 "세션별, IP별"을 가르고(KAN-38 AC),
     * {@code scope}가 다섯 축 중 어느 것인지를 말한다.
     */
    public static final String RATE_LIMITED = "accentury.ratelimit.rejected";

    // ---- 세션 (SessionMetrics) ----

    /** 아직 만료되지 않은 세션 행 수 - KAN-24 트리거 "동시 응시자 만 명대"의 측정값이다. */
    public static final String SESSIONS_ACTIVE = "accentury.sessions.active";

    // ---- 분석 (AnalysisMetrics) ----

    /** 전 인스턴스의 PROCESSING 작업 수 - 큐가 없으므로 이 값이 곧 AI에 걸린 압력이다. */
    public static final String ANALYSIS_PROCESSING = "accentury.analysis.processing";

    /** 이 인스턴스가 붙들고 있는 전달 건수 ({@code AnalysisBacklog}) - 태스크별 몫이다. */
    public static final String ANALYSIS_INFLIGHT = "accentury.analysis.inflight";

    /**
     * 타임아웃으로 종결된 작업 수 - 태그 {@code reason}은 {@code stuck}(실행 잔류),
     * {@code lost}(큐 유실)다.
     */
    public static final String ANALYSIS_TIMEOUTS = "accentury.analysis.timeouts";

    /**
     * 폴링 간격 산출 횟수 - 태그 {@code congested}가 {@code true}면 혼잡 간격을 준 회차다.
     * 혼잡 발동 비율은 {@code true} / (전체)다.
     */
    public static final String ANALYSIS_POLL_DECISIONS = "accentury.analysis.poll";

    /** 전달 접수부터 종결까지 걸린 시간 - NFR-PF-01(3초)의 측정값이다. */
    public static final String ANALYSIS_DURATION = "accentury.analysis.duration";

    /**
     * AI가 판정 실패(§4.1의 422)로 답한 건수 (KAN-272) - 태그 {@code reason}은 {@code unscorable}
     * (결과에 NaN이 섞인 채점 불가), {@code misread}(제시 문장과 다른 발화), {@code other}(그 밖의
     * 판정 코드)다. 코드 이름을 그대로 태그로 쓰지 않는 것은 값의 가짓수를 닫아 두기 위해서다
     * (위 "지표를 늘릴 때의 비용").
     */
    public static final String ANALYSIS_JUDGED = "accentury.analysis.judged";

    // ---- 결과 (ResultWaitMetrics) ----

    /**
     * 결과 화면 대기 시간 (KAN-284) - 세션의 첫 {@code /complete} 호출부터 READY를 돌려준 호출까지다. 세션당 1건이고
     * 첫 호출에 바로 READY면 0이다. 폴링 간격이 포함된 사용자 체감 시간이라 {@link #ANALYSIS_DURATION}(음성 문항 1건의
     * 분석 소요)과 다르다. 경보 {@code result-wait-high}가 P95를 읽는다 (infra/modules/monitoring).
     */
    public static final String RESULT_WAIT = "accentury.result.wait";

    // ---- 학습 데이터 (S3TrainingSampleStore, 수집을 켠 환경 한정) ----

    /**
     * 학습 샘플 저장 시도 수 - 태그 {@code result}는 {@code saved} | {@code label_saved} | {@code failed} |
     * {@code skipped}다 (KAN-201). {@code label_saved}는 동의하지 않은 익명 세션의 라벨 전용 저장이고 (KAN-274),
     * {@code skipped}는 업로드와 저장 사이에 동의가 철회된 건이다 (KAN-269).
     * 실패는 분석 결과에 영향을 주지 않으므로 이 지표와 WARN 로그가 유일한 신호다.
     */
    public static final String TRAINING_SAMPLES = "accentury.training.samples";

    // ---- 사투리 텍스트 번역 (translation 패키지, KAN-266) ----

    /**
     * 번역 요청 수 - 태그 {@code result}는 {@code success} | {@code rejected} | {@code too_long} | {@code limited} |
     * {@code llm_failed}(명세서 §3.18의 결과 종류와 같다), 태그 {@code direction}은 {@code toDialect} | {@code toStandard}다
     * (KAN-316). 400과 401은 세지 않는다.
     */
    public static final String TRANSLATION_REQUESTS = "accentury.translation.requests";

    /**
     * Gemini 호출 시도 수 (재시도 포함) - 태그 {@code outcome}은 {@code ok} | {@code rate_limited} | {@code error}다.
     * {@code rate_limited}는 사업자 무료 한도 소진(429)이고 경보 {@code translation-quota-exhausted}가 읽는다
     * (infra/modules/monitoring). {@code error}는 5xx, 그 밖의 4xx, 연결 실패, 시간 초과다.
     */
    public static final String TRANSLATION_LLM_CALLS = "accentury.translation.llm.calls";

    /**
     * 번역 기록(S3) 저장 시도 수 - 태그 {@code result}는 {@code saved} | {@code failed}다. 기록 버킷이 있는 환경(prod)에서만
     * 생긴다. 저장 실패는 번역 응답에 영향이 없으므로 이 지표와 WARN 로그가 유일한 신호다.
     */
    public static final String TRANSLATION_RECORDS = "accentury.translation.records";

    // ---- 이용 후기 (FeedbackNotifyConfig) ----

    /**
     * 큐 포화로 버린 후기 슬랙 알림 수 (KAN-211, Codex 리뷰 P1). 태그는 없다 - 폐기 사유가 하나뿐이다.
     * <p>
     * 폐기 자체는 설계다 ({@code FeedbackNotifyConfig}) - 알림은 부수 기능이고 후기 원본은 DB에
     * 그대로 있다. 다만 아무 흔적 없이 버리면 "슬랙이 조용한 날"과 "알림이 통째로 사라진 날"이
     * 구분되지 않는다. 이 값이 0보다 크면 실행기 용량이나 슬랙 응답 시간을 봐야 한다는 뜻이다.
     */
    public static final String FEEDBACK_NOTIFY_DROPPED = "accentury.feedback.notify.dropped";

    /** 경보가 읽는 유일한 백분위. 늘리면 지표 수가 그만큼 늘어난다. */
    public static final double PERCENTILE = 0.95;

    /**
     * 백분위 창은 발행 주기와 같아야 한다 - {@code management.cloudwatch.metrics.export.step}
     * (배포에서 1분)와 맞춘 값이다. 기본값(2분, 버퍼 3개)이면 한 번 튄 지연이 두 발행 주기에
     * 걸쳐 보고돼 경보가 지속 시간을 실제보다 길게 읽는다.
     */
    public static final Duration PERCENTILE_WINDOW = Duration.ofMinutes(1);

    private ServiceMetrics() {
    }

    /**
     * 지연 지표용 Timer를 만든다 - 백분위 창과 발행 백분위를 한 곳에서 정한다.
     * 등록 자체는 {@link #registerPercentiles}가 이어서 한다.
     */
    public static Timer.Builder latencyTimer(String name, String description) {
        return Timer.builder(name)
                .description(description)
                .publishPercentiles(PERCENTILE)
                // 히스토그램 버킷은 내보내지 않는다 - CloudWatch가 읽지 않는데 지표 수만 늘린다.
                .publishPercentileHistogram(false)
                .distributionStatisticExpiry(PERCENTILE_WINDOW);
    }

    /**
     * Timer의 백분위를 게이지로 등록한다 - 이것이 없으면 CloudWatch에 P95가 아예 올라가지 않는다
     * (위 "CloudWatch에 실리는 이름" 참고).
     * <p>
     * Micrometer의 {@link HistogramGauges}를 그대로 쓴다 - 발행 주기마다 스냅샷을 한 번만 뜨는
     * 처리가 들어 있어, 백분위 게이지를 직접 만들면 폴링마다 스냅샷을 떠 값이 게이지끼리 어긋난다.
     */
    public static void registerPercentiles(Timer timer, MeterRegistry registry) {
        HistogramGauges.registerWithCommonFormat(timer, registry);
    }

    /**
     * 내보내지 않는 Timer를 두는 전용 레지스트리 (KAN-381). 백분위 게이지만 CloudWatch로 내보내고 Timer 자신의 통계
     * (sum, count, avg, max)는 내보내지 않으려 할 때, Timer는 여기 두고 {@link #registerPercentiles}로 게이지만 주
     * 레지스트리에 건다. 주 레지스트리의 허용 목록으로 Timer를 막는 길은 없다 - 배포에서는 CloudWatch 레지스트리가 유일한
     * 레지스트리라 막힌 Timer는 noop이 되고, noop Timer에는 백분위 게이지가 생기지 않는다.
     * <p>
     * 기준 시간 단위를 밀리초로 둔다. 백분위 게이지의 값과 단위는 Timer가 속한 레지스트리의 기준 단위를 따르는데
     * ({@link HistogramGauges#registerWithCommonFormat}), CloudWatch 레지스트리는 밀리초이고 {@link SimpleMeterRegistry}의
     * 기본은 초다. 그대로 두면 경보가 읽는 값이 1000분의 1로 줄고 단위도 Seconds로 바뀐다. 백분위 창은 Timer가 직접
     * 정하므로({@link #latencyTimer}의 {@link #PERCENTILE_WINDOW}) 레지스트리가 바뀌어도 같다.
     */
    public static MeterRegistry unexportedTimerRegistry() {
        return new SimpleMeterRegistry() {
            @Override
            protected TimeUnit getBaseTimeUnit() {
                return TimeUnit.MILLISECONDS;
            }
        };
    }
}
