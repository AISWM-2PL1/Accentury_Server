package app.accentury.backend.common;

import app.accentury.backend.observability.ServiceMetrics;
import io.micrometer.cloudwatch2.CloudWatchConfig;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.config.MeterFilterReply;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * CloudWatch 내보내기 조립의 두 규칙 - 경보가 읽는 지표만 나가고(KAN-371), Micrometer 설정 키가
 * Boot 모양의 프로퍼티({@code management.cloudwatch.metrics.export.*})에서 읽힌다(KAN-36).
 */
class CloudWatchMetricsConfigTest {

    /** Terraform 경보의 지표 이름. 값을 따옴표로 적은 backend 지표만 잡는다 (accentury/ai 지표는 이름이 accentury.로 시작하지 않는다). */
    private static final Pattern ALARM_METRIC = Pattern.compile("metric_name\\s*=\\s*\"(accentury\\.[^\"]+)\"");

    /** 경보의 dimensions 블록. env = var.env처럼 따옴표 없는 값은 아래 KEY_VALUE에 걸리지 않는다. */
    private static final Pattern DIMENSIONS = Pattern.compile("dimensions\\s*=\\s*\\{([^}]*)}");

    private static final Pattern KEY_VALUE = Pattern.compile("(\\w+)\\s*=\\s*\"([^\"]*)\"");

    /** 레지스트리가 미터 종류마다 붙이는 접미사 (ServiceMetrics javadoc "CloudWatch에 실리는 이름"). */
    private static final Pattern REGISTRY_SUFFIX = Pattern.compile("\\.(value|count|sum|avg|max)$");

    @Test
    void Terraform_경보가_읽는_backend_지표는_전부_내보내기_필터를_통과한다() throws IOException {
        // 허용 목록에서 빠진 지표에 경보를 걸면 경보는 결측으로만 남고(전부 notBreaching) 아무도 모른다.
        // 그래서 경보가 적어 둔 이름과 차원을 그대로 미터 ID로 되돌려 필터에 태운다.
        int checked = 0;
        for (Path file : List.of(Path.of("..", "infra", "modules", "monitoring", "main.tf"),
                Path.of("..", "infra", "modules", "ai-host", "main.tf"))) {
            assumeTrue(Files.exists(file), file + " 없음 - 레포 밖 실행");
            String text = Files.readString(file);
            Matcher metric = ALARM_METRIC.matcher(text);
            while (metric.find()) {
                String meterName = REGISTRY_SUFFIX.matcher(metric.group(1)).replaceFirst("");
                Matcher dimensions = DIMENSIONS.matcher(text);
                assertTrue(dimensions.find(metric.end()), metric.group(1) + " 뒤에 dimensions가 없다");
                List<Tag> tags = new ArrayList<>();
                Matcher pair = KEY_VALUE.matcher(dimensions.group(1));
                while (pair.find()) {
                    tags.add(Tag.of(pair.group(1), pair.group(2)));
                }
                assertEquals(MeterFilterReply.NEUTRAL,
                        CloudWatchMetricsConfig.alarmMetricsOnly().accept(id(meterName, Tags.of(tags))),
                        file.getFileName() + "의 경보 지표 " + metric.group(1) + " " + tags + "가 내보내기 필터에 막힌다");
                checked++;
            }
        }
        // monitoring 7곳(타임아웃 두 사유 포함). ai-host 모듈의 확대와 축소 경보 2곳은 KAN-381에서 없어졌지만, 그 모듈에
        // 경보가 다시 생기면 함께 검사하도록 파일 목록에는 남겨 둔다.
        assertTrue(checked >= 7, "경보 지표를 " + checked + "개밖에 읽지 못했다 - 정규식이 Terraform 모양과 어긋났다");
    }

    @Test
    void 허용_목록의_이름은_ServiceMetrics_상수다() throws Exception {
        // 허용 목록 쪽 오타는 위 테스트가 못 잡는다(경보와 함께 틀리면 둘 다 통과한다). 이름의 정본과 대조한다.
        Set<String> names = new HashSet<>();
        for (Field field : ServiceMetrics.class.getDeclaredFields()) {
            if (field.getType() == String.class && Modifier.isStatic(field.getModifiers())) {
                String name = (String) field.get(null);
                names.add(name);
                names.add(name + ".percentile");
            }
        }
        for (String exported : CloudWatchMetricsConfig.EXPORTED.keySet()) {
            assertTrue(names.contains(exported), exported + "는 ServiceMetrics에 없는 이름이다");
        }
    }

    @Test
    void 판정과_번역_호출은_경보가_읽는_태그_값만_내보낸다() {
        assertEquals(MeterFilterReply.NEUTRAL, accept(ServiceMetrics.ANALYSIS_JUDGED, Tags.of("reason", "unscorable")));
        assertEquals(MeterFilterReply.DENY, accept(ServiceMetrics.ANALYSIS_JUDGED, Tags.of("reason", "misread")));
        assertEquals(MeterFilterReply.DENY, accept(ServiceMetrics.ANALYSIS_JUDGED, Tags.of("reason", "other")));
        assertEquals(MeterFilterReply.NEUTRAL, accept(ServiceMetrics.TRANSLATION_LLM_CALLS, Tags.of("outcome", "rate_limited")));
        assertEquals(MeterFilterReply.DENY, accept(ServiceMetrics.TRANSLATION_LLM_CALLS, Tags.of("outcome", "ok")));
        assertEquals(MeterFilterReply.DENY, accept(ServiceMetrics.TRANSLATION_LLM_CALLS, Tags.of("outcome", "error")));
    }

    @Test
    void 결과_대기는_백분위_게이지만_내보낸다() {
        // Timer는 내보내지 않는 전용 레지스트리에 있다 (ResultWaitMetrics, KAN-381). 혹시 주 레지스트리로 와도 막혀
        // avg, count, max, sum 4개가 커스텀 지표로 올라가지 않는다.
        assertEquals(MeterFilterReply.DENY, accept(ServiceMetrics.RESULT_WAIT, Tags.empty()));
        assertEquals(MeterFilterReply.NEUTRAL, accept(ServiceMetrics.RESULT_WAIT + ".percentile", Tags.of("phi", "0.95")));
    }

    @Test
    void 경보가_읽지_않는_서비스_지표와_JVM_지표는_막는다() {
        // 이름 x 차원마다 월 0.30달러다 (KAN-371에서 대시보드와 함께 정리).
        assertEquals(MeterFilterReply.DENY, accept(ServiceMetrics.HTTP_REQUESTS, Tags.empty()));
        assertEquals(MeterFilterReply.DENY, accept(ServiceMetrics.HTTP_REQUESTS + ".percentile", Tags.of("phi", "0.95")));
        assertEquals(MeterFilterReply.DENY, accept(ServiceMetrics.ANALYSIS_DURATION, Tags.empty()));
        assertEquals(MeterFilterReply.DENY, accept(ServiceMetrics.RATE_LIMITED, Tags.of("axis", "ip", "scope", "AUTH")));
        assertEquals(MeterFilterReply.DENY, accept(ServiceMetrics.TRAINING_SAMPLES, Tags.of("result", "saved")));
        assertEquals(MeterFilterReply.DENY, accept(ServiceMetrics.TRANSLATION_REQUESTS, Tags.of("result", "success")));
        assertEquals(MeterFilterReply.DENY, accept("accentury.upload.temp.files", Tags.empty()));
        assertEquals(MeterFilterReply.DENY, accept("jvm.memory.used", Tags.empty()));
        assertEquals(MeterFilterReply.DENY, accept("http.server.requests", Tags.empty()));
    }

    @Test
    void Micrometer_설정_키를_Boot_모양_프로퍼티에서_읽는다() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("management.cloudwatch.metrics.export.namespace", "accentury/backend")
                .withProperty("management.cloudwatch.metrics.export.step", "30s");

        CloudWatchConfig config = CloudWatchMetricsConfig.config(environment);

        assertEquals("accentury/backend", config.namespace());
        assertEquals(Duration.ofSeconds(30), config.step());
        // 프로퍼티가 없는 키는 Micrometer 기본값으로 떨어진다 (CloudWatch PutMetricData 상한인 1000).
        assertEquals(1000, config.batchSize());
    }

    @Test
    void 배포_프로파일_yml이_레지스트리가_요구하는_키를_전부_준다() throws IOException {
        // 부팅 테스트는 전부 export를 끄고 돈다(올릴 곳도 자격 증명도 없다) - 그래서 키 이름 하나가 어긋나도
        // CI는 초록이고 배포 기동에서야 죽는다 (리뷰). yml 자체를 읽어 조립 경로를 한 번 지나게 한다.
        StandardEnvironment environment = new StandardEnvironment();
        new YamlPropertySourceLoader()
                .load("deploy", new ClassPathResource("application-deploy.yml"))
                .forEach(environment.getPropertySources()::addLast);

        assertEquals("true", environment.getProperty(CloudWatchMetricsConfig.PROPERTY_PREFIX + "enabled"));
        assertEquals("ap-northeast-2", environment.getRequiredProperty(CloudWatchMetricsConfig.PROPERTY_PREFIX + "region"));
        CloudWatchConfig config = CloudWatchMetricsConfig.config(environment);
        // 네임스페이스는 compute 모듈 IAM 조건과 경보(infra/modules/monitoring)가 보는 이름과 같아야 한다.
        assertEquals("accentury/backend", config.namespace());
        assertEquals(Duration.ofMinutes(1), config.step());
        assertEquals("staging", environment.resolvePlaceholders("${ACCENTURY_ENV:staging}"),
                "env 태그는 기동 스크립트가 넣는 ACCENTURY_ENV 자리표시자다");
    }

    private static MeterFilterReply accept(String name, Tags tags) {
        return CloudWatchMetricsConfig.alarmMetricsOnly().accept(id(name, tags));
    }

    private static Meter.Id id(String name, Tags tags) {
        return new Meter.Id(name, tags, null, null, Meter.Type.OTHER);
    }
}
