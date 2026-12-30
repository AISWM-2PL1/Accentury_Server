package app.accentury.backend.common;

import app.accentury.backend.observability.ServiceMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * API 요청 제한 정책의 한 자리 (API 명세서 §2.5, KAN-28. SRS에는 요청 제한 NFR이 없다 - NFR-SC-04는 내부 서비스 격리다).
 * <p>
 * 명세의 "IP 단위 + 세션 단위 이중 제한"을 범위(scope)별 한도로 편다 - 판정 로직은
 * {@link FixedWindowRateLimiter} 하나이고, 여기는 어떤 경로를 무엇으로 세는지와
 * 한도만 정한다. 흩어져 있던 업로드(KAN-23)와 완료(KAN-16) 제한도 여기로 모았다:
 * 제한 축이 다섯이 되면서 범위마다 클래스와 정리 스케줄을 하나씩 두면 스케줄러 풀만
 * 잠식하고 정책을 한눈에 볼 수 없기 때문이다.
 *
 * <h4>키 선택 규칙</h4>
 * <ul>
 *   <li>인증 없는 경로(세션 생성, 로그인과 refresh)는 <b>IP</b>가 유일한 키다 - 요청자를 가릴 다른 값이 없다.</li>
 *   <li>인증 뒤 경로는 <b>세션</b>이 키다 - NAT 뒤의 정상 응시자들이 서로의 한도를
 *       깎으면 안 된다.</li>
 *   <li>업로드만 둘 다다 - 본문이 큰 유일한 경로라 파싱 비용을 IP로 먼저 끊고
 *       (multipart 해석 전 {@code UploadRateLimitFilter}), 인증 뒤에 세션으로 다시 센다.</li>
 * </ul>
 *
 * <h4>인메모리, 인스턴스별 - 의도된 것이다 (KAN-167)</h4>
 * backend가 Fargate 태스크 여러 개로 돌면(KAN-165, KAN-168) 카운터가 태스크마다 따로 있어
 * 실효 한도가 "설정값 x 태스크 수"로 풀린다 (ALB가 요청을 나눠 주므로 한 키의 요청이 여러
 * 태스크에 흩어진다). 이것을 수용하고 Redis로 외부화하지 않는다:
 * <ul>
 *   <li>IP 축(세션 생성, 업로드)은 WAF의 rate 규칙(KAN-149)이 엣지에서 한 번 더 막는다 -
 *       CloudFront 앞이라 태스크 수와 무관하다. 단 WAF가 Block 모드일 때 성립하는 수용이다.
 *       prod는 Block이다({@code waf_enforce = true}, KAN-171).
 *       AUTH 축은 {@code rate-limit-auth}가 보완한다 (KAN-244) - 로그인은 요청마다 외부 IdP를 불러
 *       태스크 수만큼 풀린 한도가 곧 IdP 쿼터 소진으로 이어지므로, 그 규칙은 다른 rate 규칙과 달리
 *       backend 한도보다 낮게 둬 엣지에서 먼저 자른다.</li>
 *   <li>세션 축은 토큰 하나가 낼 수 있는 요청을 태스크 수(최대 3)배까지 허용하는 것인데,
 *       한도 자체가 정상 응시의 여유 배수라 3배여도 GPU 보호(문항당 시도 상한, §5.1)와
 *       DB 부하 양쪽에 실질 영향이 없다.</li>
 * </ul>
 * Redis 전환을 다시 검토할 조건은 둘이다 - 요청 제한 우회가 실제 문제로 관측될 때(WAF 로그의
 * IP당 요청이 한도의 태스크 수 배를 넘거나, 세션 축 남용이 GPU 비용으로 드러날 때), 또는
 * 폴링 부하 증가로 세션 저장소를 옮길 때(§2.1). 그때 회로 차단기와 혼잡 판정 캐시도 같이 간다.
 * 임계치는 부하 테스트 후 확정한다 (§7, KAN-40).
 */
@Component
public class RateLimits {

    /**
     * 제한 축 - 이름이 곧 "무엇을 무엇으로 세는가"다.
     * <p>
     * {@link #axis()}는 그 "무엇으로"의 세 갈래(IP인가 세션인가 계정인가)이고, 429 지표의 태그로 나간다
     * (KAN-38 AC "429 발생률을 세션별, IP별로 구분해 볼 수 있다"). 세션 ID나 IP 자체를 태그로
     * 쓰지 않는 이유는 {@link ServiceMetrics}에 있다 - 값이 열려 있으면 요금이 트래픽에 비례한다.
     */
    public enum Scope {
        /** {@code POST /v0/sessions} - IP당 (인증 없는 유일한 쓰기 경로, §3.1) */
        SESSION_CREATE("ip"),
        /** 음성 업로드 - IP당 (§3.3, multipart 해석 전에 집행) */
        VOICE_UPLOAD_IP("ip"),
        /** 음성 업로드 - 세션당 (§3.3, 인증 뒤 집행) */
        VOICE_UPLOAD_SESSION("session"),
        /** 어휘 답안 - 세션당 (§3.5) */
        VOCAB_ANSWER("session"),
        /** 완료 폴링 - 세션당 (§3.6) */
        COMPLETE("session"),
        /** 이용 후기 - 세션당 (KAN-211) */
        FEEDBACK("session"),
        /** 로그인과 refresh - IP당, 두 경로가 한 통 (§2.5, KAN-223). 인증 없는 경로라 IP가 유일한 키다. */
        AUTH("ip"),
        /**
         * 단어 학습의 쓰기 세 경로(시도 시작, 답안, 완료) - 계정당, 한 통 (§2.5, §3.16, KAN-265). Access 토큰
         * 뒤의 경로라 세션이 아니라 계정 id가 키다 - 학습에는 세션이 없다. 축 이름이 셋째인 {@code user}다.
         */
        WORD_LEARNING("user"),
        /** 억양 학습 녹음 업로드 - 계정당 (§2.5, §3.19, KAN-267). AI 추론을 쓰는 경로라 단어 학습과 따로 센다. */
        INTONATION_LEARNING("user"),
        /**
         * 억양 학습 녹음 업로드 - IP당 (§2.5, KAN-299). 레벨테스트의 {@link #VOICE_UPLOAD_IP}와 같은 자리(multipart
         * 해석 전, {@code UploadRateLimitFilter})에서 집행하되 통은 따로다 - 같은 IP에서 학습 홍수가 레벨테스트
         * 업로드까지 막지 않게 한다.
         */
        INTONATION_UPLOAD_IP("ip"),
        /**
         * 전국 순위 조회와 별명 다시 뽑기 - 계정당, 한 통 (§2.5, §3.23, KAN-387). 조회마다 순위를 다시 계산하므로 한 계정의
         * 연속 호출을 끊는다. 정상은 화면을 열거나 새로 고칠 때 한 번이다.
         */
        LEADERBOARD("user"),
        /**
         * 사투리 번역 요청 - 계정당 (§2.5, KAN-322). 한 계정의 연속 호출이 프로젝트 몫 Gemini RPM 15를 채워 다른 사용자의 429가
         * 되는 것을 막는다. 다른 축처럼 태스크 수만큼 풀리므로 하루 총량은 이 축이 아니라 DB에서 세는 호출 수 상한(translation_quota)이 맡는다.
         */
        TRANSLATION("user"),
        /** 번역 결과 신고 - 계정당 (§2.5, §3.22, KAN-343). 건마다 슬랙 알림이 나가므로 번역 요청과 따로 센다. */
        TRANSLATION_REPORT("user"),
        /**
         * 번역 결과 신고 - IP당 (§2.5, §3.22, PR #70 리뷰). 게스트 계정은 IP당 하루 여러 개를 만들 수 있어 계정 축만으로는
         * 한 IP가 계정 수만큼 신고를 보낸다. 신고는 건마다 슬랙 메시지가 나가므로 IP로 한 번 더 묶는다.
         */
        TRANSLATION_REPORT_IP("ip");

        private final String axis;

        Scope(String axis) {
            this.axis = axis;
        }

        /** 이 축이 무엇을 키로 세는가 - {@code ip}, {@code session}, {@code user}(계정, KAN-265). */
        public String axis() {
            return axis;
        }
    }

    private final Map<Scope, FixedWindowRateLimiter> limiters;
    private final Map<Scope, Counter> rejections;

    @Autowired
    public RateLimits(AccenturyProperties properties, MeterRegistry meterRegistry) {
        this(limitsFrom(properties), Clock.systemUTC(), meterRegistry);
    }

    RateLimits(Map<Scope, Integer> limitsPerMinute, Clock clock, MeterRegistry meterRegistry) {
        Map<Scope, FixedWindowRateLimiter> byScope = new EnumMap<>(Scope.class);
        Map<Scope, Counter> byScopeRejections = new EnumMap<>(Scope.class);
        for (Scope scope : Scope.values()) {
            Integer limit = limitsPerMinute.get(scope);
            if (limit == null) {
                // 축을 추가하고 한도를 안 정하면 그 경로만 조용히 무제한이 된다 - 기동 시점에 세운다.
                throw new IllegalStateException("요청 제한 한도가 없는 범위: " + scope);
            }
            if (limit < 1) {
                // 없는 한도의 반대쪽 사고다 - 0이면 첫 요청부터 429라 그 경로가 통째로 막힌다.
                // 한도가 네 개 설정 섹션에 흩어져 있어(§2.5) 부분만 채운 배포 설정에서 나온다.
                throw new IllegalStateException(
                        "요청 제한 한도는 1 이상이어야 한다: " + scope + "=" + limit);
            }
            byScope.put(scope, new FixedWindowRateLimiter(limit, clock));
            // 축마다 미리 등록한다 - 429가 처음 나는 순간에 만들면, 아무도 한도를 넘지 않은
            // 동안 그 축의 지표가 아예 없어 읽는 쪽이 "0"과 "모름"을 구분하지 못한다.
            byScopeRejections.put(scope, Counter.builder(ServiceMetrics.RATE_LIMITED)
                    .description("429로 끊긴 요청 수 - 재시도 폭풍과 임계치 적절성의 신호 (KAN-38)")
                    .tag("axis", scope.axis())
                    .tag("scope", scope.name())
                    .register(meterRegistry));
        }
        this.limiters = Map.copyOf(byScope);
        this.rejections = Map.copyOf(byScopeRejections);
    }

    /** 설정에서 범위별 한도를 뽑는다 - 한도가 어느 설정 키에서 오는지가 여기 한 곳에 있다. */
    private static Map<Scope, Integer> limitsFrom(AccenturyProperties properties) {
        return Map.ofEntries(
                Map.entry(Scope.SESSION_CREATE, properties.session().rateLimitPerMinute()),
                Map.entry(Scope.VOICE_UPLOAD_IP, properties.upload().rateLimitPerMinute()),
                Map.entry(Scope.VOICE_UPLOAD_SESSION, properties.upload().sessionRateLimitPerMinute()),
                Map.entry(Scope.VOCAB_ANSWER, properties.vocab().rateLimitPerMinute()),
                Map.entry(Scope.COMPLETE, properties.completion().rateLimitPerMinute()),
                Map.entry(Scope.FEEDBACK, properties.feedback().rateLimitPerMinute()),
                Map.entry(Scope.AUTH, properties.auth().rateLimitPerMinute()),
                Map.entry(Scope.WORD_LEARNING, properties.learning().rateLimitPerMinute()),
                Map.entry(Scope.INTONATION_LEARNING, properties.learning().intonationRateLimitPerMinute()),
                Map.entry(Scope.INTONATION_UPLOAD_IP, properties.learning().intonationIpRateLimitPerMinute()),
                Map.entry(Scope.LEADERBOARD, AccenturyProperties.Learning.LEADERBOARD_RATE_LIMIT_PER_MINUTE),
                Map.entry(Scope.TRANSLATION, properties.translation().rateLimitPerMinute()),
                Map.entry(Scope.TRANSLATION_REPORT, AccenturyProperties.Translation.REPORT_RATE_LIMIT_PER_MINUTE),
                Map.entry(Scope.TRANSLATION_REPORT_IP,
                        AccenturyProperties.Translation.REPORT_IP_RATE_LIMIT_PER_MINUTE));
    }

    /**
     * 한도 초과면 429 {@code RATE_LIMITED} + {@code Retry-After} (§2.2, §2.3).
     * 초과 건은 축별로 센다 (KAN-38) - 429가 어느 축에서 나는지가 임계치를 어디서 올릴지를 정한다.
     */
    public void check(Scope scope, String key) {
        try {
            limiters.get(scope).check(key);
        } catch (ApiException e) {
            rejections.get(scope).increment();
            throw e;
        }
    }

    /**
     * 지나간 윈도우 정리 - 무계정 서비스라 IP와 세션 키가 무한히 쌓이는 것을 막는다.
     * 판정에는 영향이 없다(만료 윈도우는 {@code check}가 이미 무시한다) - 순수한 메모리 관리다.
     */
    @Scheduled(initialDelay = 10, fixedDelay = 10, timeUnit = TimeUnit.MINUTES)
    public void evictExpired() {
        limiters.values().forEach(FixedWindowRateLimiter::evictExpired);
    }

    /** 추적 중인 키 수 - 정리가 실제로 맵을 줄이는지 확인하는 관찰점이다. */
    int trackedKeys(Scope scope) {
        return limiters.get(scope).trackedKeys();
    }
}
