package app.accentury.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * 직전 릴리스의 스키마 위에 새 마이그레이션이 올라가는지 본다 (KAN-380).
 *
 * <p>다른 테스트는 빈 DB에서 V1부터 올린다. 운영은 그렇지 않다 - prod RDS는 직전 릴리스까지 적용된 스키마에
 * 사용자 데이터가 들어 있는 상태에서 새 마이그레이션을 받는다. staging이 있던 동안은 그 차이를 staging 배포가
 * 먼저 겪었고(KAN-372로 없앴다), 이제 이 테스트가 PR에서 본다. 순서는 이렇다.
 *
 * <ol>
 *   <li>{@code ACCENTURY_PREVIOUS_MIGRATIONS} 디렉터리(Release 브랜치의 {@code db/migration})로 새 DB를 올린다.
 *   <li>사용자 데이터 자리 표시로 빈 표마다 합성 행을 한 줄씩 넣는다. NOT NULL 컬럼 추가처럼 행이 있어야만 깨지는
 *       마이그레이션을 잡으려는 것이다. 실사용자 데이터는 쓰지 않는다.
 *   <li>지금 브랜치의 마이그레이션(classpath)으로 같은 DB를 올린다. Flyway가 이미 적용된 버전의 체크섬도 대조하므로
 *       릴리스에 나간 마이그레이션 파일을 고친 PR도 여기서 걸린다.
 *   <li>빈 DB에 지금 마이그레이션만 올린 스키마와 컬럼, 제약, 인덱스가 같은지 대조한다.
 * </ol>
 *
 * <p>환경 변수가 없으면 건너뛴다. CI의 backend-test job이 Release의 마이그레이션을 꺼내 이 변수로 넘긴다
 * (.github/workflows/test.yml). 로컬에서는 이렇게 돌린다.
 *
 * <pre>
 * mkdir -p /tmp/release-migrations
 * git archive origin/Release backend/src/main/resources/db/migration | tar -x -C /tmp/release-migrations --strip-components=6
 * ACCENTURY_PREVIOUS_MIGRATIONS=/tmp/release-migrations ./gradlew test --tests '*FlywayUpgradeFromReleaseTest' --rerun
 * </pre>
 */
@EnabledIfEnvironmentVariable(named = "ACCENTURY_PREVIOUS_MIGRATIONS", matches = ".+")
class FlywayUpgradeFromReleaseTest {

    private static final String HISTORY_TABLE = "flyway_schema_history";

    /**
     * 합성 행을 못 넣어도 되는 표와 그 이유. 비어 있는 표가 이 목록에 없는데 행을 못 넣으면 실패한다 - 그 표는 기존 행이
     * 있어야 깨지는 마이그레이션을 이 검사가 못 잡는다는 뜻이기 때문이다. 생성기를 고칠 수 없는 제약이 생기면 여기에
     * 이유와 함께 더한다. 지금은 비어 있다(2026-12-26, V23 기준 비어 있는 표 전부에 행이 들어간다).
     */
    private static final Map<String, String> UNSEEDABLE = Map.of();

    /** 체크 제약에서 컬럼과 그 컬럼에 허용된 첫 문자열 값을 뽑는다. 예: {@code (provider = ANY (ARRAY['GOOGLE'::text, ...]))}. */
    private static final Pattern CHECK_LITERAL =
            Pattern.compile("\\(*\\(?(\\w+)\\)?(?:::\\w+)? = (?:ANY \\(+ARRAY\\[)?'([^']*)'");

    @Test
    void 직전_릴리스_스키마와_데이터_위에_새_마이그레이션이_올라간다() throws Exception {
        Path previous = Path.of(System.getenv("ACCENTURY_PREVIOUS_MIGRATIONS"));
        try (Stream<Path> files = Files.list(previous)) {
            assertThat(files.anyMatch(p -> p.getFileName().toString().matches("V\\d+__.+\\.sql")))
                    .as("직전 릴리스 마이그레이션 디렉터리에 V*.sql이 없다: %s", previous)
                    .isTrue();
        }

        String upgraded = createDatabase("kan380_upgrade");
        String fresh = createDatabase("kan380_fresh");

        String releaseLocation = "filesystem:" + previous.toAbsolutePath();
        flyway(upgraded, releaseLocation).migrate();
        String releaseVersion = flyway(upgraded, releaseLocation).info().current().getVersion().getVersion();

        Seeding seeding = seedOneRowPerTable(upgraded);
        System.out.printf(
                "[KAN-380] 직전 릴리스 V%s, 표 %d개 중 합성 행 %d개, 마이그레이션이 이미 채운 표 %d개%s%n",
                releaseVersion,
                seeding.tables(),
                seeding.seeded().size(),
                seeding.prefilled().size(),
                seeding.failures().isEmpty() ? "" : ", 못 넣은 표 " + seeding.failures());
        Map<String, String> unexpected = new LinkedHashMap<>(seeding.failures());
        unexpected.keySet().removeAll(UNSEEDABLE.keySet());
        assertThat(unexpected)
                .as("비어 있는 표에 합성 행을 못 넣었다. 이 표는 기존 행이 있어야 깨지는 마이그레이션을 못 잡는다 - "
                        + "생성기(placeholder, checkLiterals)를 고치거나 이유와 함께 UNSEEDABLE에 더한다")
                .isEmpty();

        flyway(upgraded, "classpath:db/migration").migrate();
        flyway(fresh, "classpath:db/migration").migrate();

        assertThat(currentVersion(upgraded))
                .as("올린 DB와 빈 DB의 최종 버전")
                .isEqualTo(currentVersion(fresh));
        assertThat(snapshot(upgraded))
                .as("직전 릴리스에서 올린 스키마가 빈 DB에서 만든 스키마와 다르다")
                .containsExactlyElementsOf(snapshot(fresh));
    }

    private static Flyway flyway(String database, String location) {
        // 운영 설정(application.yml spring.flyway)과 같게 둔다: 플레이스홀더 치환을 끈다.
        return Flyway.configure()
                .dataSource(jdbcUrl(database), PostgresTestcontainer.username(), PostgresTestcontainer.password())
                .locations(location)
                .placeholderReplacement(false)
                .load();
    }

    private static String currentVersion(String database) {
        return flyway(database, "classpath:db/migration").info().current().getVersion().getVersion();
    }

    private static String jdbcUrl(String database) {
        return "jdbc:postgresql://" + PostgresTestcontainer.host() + ":" + PostgresTestcontainer.port() + "/" + database;
    }

    private static Connection connect(String database) throws SQLException {
        return DriverManager.getConnection(
                jdbcUrl(database), PostgresTestcontainer.username(), PostgresTestcontainer.password());
    }

    /** 다른 테스트가 쓰는 공용 DB를 건드리지 않도록 같은 컨테이너에 이 테스트만의 DB를 만든다. */
    private static String createDatabase(String prefix) throws SQLException {
        String name = prefix + "_" + Long.toHexString(System.nanoTime());
        try (Connection c = connect(PostgresTestcontainer.database()); Statement s = c.createStatement()) {
            s.execute("create database " + name);
        }
        return name;
    }

    private record Seeding(int tables, List<String> seeded, List<String> prefilled, Map<String, String> failures) {}

    private record Column(String name, String dataType, String udtName, boolean nullable, boolean hasDefault,
            boolean generated, Integer maxLength) {}

    private record ForeignKey(String column, String refTable, String refColumn) {}

    /**
     * 표마다 합성 행 한 줄을 넣는다. 외래 키가 가리키는 표부터 넣고, 기본값이 있거나 생성되는 컬럼은 DB에 맡긴다.
     * 값은 형식만 맞춘 자리 표시다. 체크 제약이 문자열 목록을 요구하면 그 목록의 첫 값을 쓴다.
     */
    private static Seeding seedOneRowPerTable(String database) throws SQLException {
        try (Connection c = connect(database)) {
            c.setAutoCommit(false);
            List<String> tables = query(c, """
                    select table_name from information_schema.tables
                    where table_schema = 'public' and table_type = 'BASE TABLE' and table_name <> '%s'
                    order by table_name""".formatted(HISTORY_TABLE));
            Map<String, List<ForeignKey>> foreignKeys = foreignKeys(c);
            Map<String, Map<String, String>> checkLiterals = checkLiterals(c);

            List<String> seeded = new ArrayList<>();
            List<String> prefilled = new ArrayList<>();
            Map<String, String> failures = new LinkedHashMap<>();
            for (String table : topologicalOrder(tables, foreignKeys)) {
                Map<String, ForeignKey> fkByColumn = new HashMap<>();
                for (ForeignKey fk : foreignKeys.getOrDefault(table, List.of())) {
                    fkByColumn.put(fk.column(), fk);
                }
                List<String> names = new ArrayList<>();
                List<String> values = new ArrayList<>();
                for (Column col : columns(c, table)) {
                    if (col.generated() || col.hasDefault()) {
                        continue;
                    }
                    ForeignKey fk = fkByColumn.get(col.name());
                    String value;
                    if (fk != null) {
                        value = fk.refTable().equals(table)
                                ? "null"
                                : "(select \"%s\" from \"%s\" limit 1)".formatted(fk.refColumn(), fk.refTable());
                    } else {
                        value = placeholder(col, checkLiterals.getOrDefault(table, Map.of()).get(col.name()));
                    }
                    names.add("\"" + col.name() + "\"");
                    values.add(value);
                }
                String sql = names.isEmpty()
                        ? "insert into \"%s\" default values".formatted(table)
                        : "insert into \"%s\" (%s) values (%s)".formatted(
                                table, String.join(", ", names), String.join(", ", values));
                // 마이그레이션이 이미 행을 넣어 둔 표(콘텐츠 정의, 단일 행 표)는 그대로 둔다.
                if (!query(c, "select 1 from \"%s\" limit 1".formatted(table)).isEmpty()) {
                    prefilled.add(table);
                    continue;
                }
                Savepoint savepoint = c.setSavepoint();
                try (Statement s = c.createStatement()) {
                    s.execute(sql);
                    seeded.add(table);
                } catch (SQLException e) {
                    c.rollback(savepoint);
                    failures.put(table, e.getMessage().lines().findFirst().orElse(e.getMessage()));
                }
            }
            c.commit();
            return new Seeding(tables.size(), seeded, prefilled, failures);
        }
    }

    private static String placeholder(Column col, String checkLiteral) {
        if (checkLiteral != null) {
            return "'" + checkLiteral.replace("'", "''") + "'";
        }
        if ("ARRAY".equals(col.dataType())) {
            return "'{}'";
        }
        return switch (col.udtName()) {
            case "uuid" -> "gen_random_uuid()";
            case "int2", "int4", "int8", "numeric", "float4", "float8" -> "1";
            case "bool" -> "false";
            case "timestamptz", "timestamp", "date", "time", "timetz" -> "now()";
            case "interval" -> "interval '1 second'";
            case "json", "jsonb" -> "'{}'";
            case "bytea" -> "'\\x00'";
            case "inet", "cidr" -> "'192.0.2.1'";
            default -> {
                String text = "kan380";
                if (col.maxLength() != null && col.maxLength() < text.length()) {
                    text = text.substring(0, col.maxLength());
                }
                yield "'" + text + "'";
            }
        };
    }

    private static List<Column> columns(Connection c, String table) throws SQLException {
        List<Column> result = new ArrayList<>();
        try (Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("""
                        select column_name, data_type, udt_name, is_nullable, column_default, is_identity,
                               is_generated, character_maximum_length
                        from information_schema.columns
                        where table_schema = 'public' and table_name = '%s'
                        order by ordinal_position""".formatted(table))) {
            while (rs.next()) {
                boolean identity = "YES".equals(rs.getString("is_identity"));
                result.add(new Column(
                        rs.getString("column_name"),
                        rs.getString("data_type"),
                        rs.getString("udt_name"),
                        "YES".equals(rs.getString("is_nullable")),
                        rs.getString("column_default") != null,
                        identity || "ALWAYS".equals(rs.getString("is_generated")),
                        (Integer) rs.getObject("character_maximum_length")));
            }
        }
        return result;
    }

    private static Map<String, List<ForeignKey>> foreignKeys(Connection c) throws SQLException {
        Map<String, List<ForeignKey>> result = new HashMap<>();
        try (Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("""
                        select cl.relname as tbl, a.attname as col, rcl.relname as ref_tbl, ra.attname as ref_col
                        from pg_constraint con
                        join pg_class cl on cl.oid = con.conrelid
                        join pg_class rcl on rcl.oid = con.confrelid
                        join lateral unnest(con.conkey, con.confkey) as k(attnum, refnum) on true
                        join pg_attribute a on a.attrelid = con.conrelid and a.attnum = k.attnum
                        join pg_attribute ra on ra.attrelid = con.confrelid and ra.attnum = k.refnum
                        where con.contype = 'f' and con.connamespace = 'public'::regnamespace""")) {
            while (rs.next()) {
                result.computeIfAbsent(rs.getString("tbl"), k -> new ArrayList<>())
                        .add(new ForeignKey(rs.getString("col"), rs.getString("ref_tbl"), rs.getString("ref_col")));
            }
        }
        return result;
    }

    private static Map<String, Map<String, String>> checkLiterals(Connection c) throws SQLException {
        Map<String, Map<String, String>> result = new HashMap<>();
        try (Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("""
                        select cl.relname as tbl, pg_get_constraintdef(con.oid) as def
                        from pg_constraint con join pg_class cl on cl.oid = con.conrelid
                        where con.contype = 'c' and con.connamespace = 'public'::regnamespace""")) {
            while (rs.next()) {
                Matcher m = CHECK_LITERAL.matcher(rs.getString("def"));
                if (m.find()) {
                    result.computeIfAbsent(rs.getString("tbl"), k -> new HashMap<>()).putIfAbsent(m.group(1), m.group(2));
                }
            }
        }
        return result;
    }

    /** 외래 키가 가리키는 표가 먼저 오게 줄 세운다. 자기 자신을 가리키는 키와 순환은 무시한다. */
    private static List<String> topologicalOrder(List<String> tables, Map<String, List<ForeignKey>> foreignKeys) {
        Set<String> done = new LinkedHashSet<>();
        Set<String> visiting = new LinkedHashSet<>();
        for (String table : tables) {
            visit(table, foreignKeys, done, visiting);
        }
        return new ArrayList<>(done);
    }

    private static void visit(String table, Map<String, List<ForeignKey>> foreignKeys, Set<String> done,
            Set<String> visiting) {
        if (done.contains(table) || !visiting.add(table)) {
            return;
        }
        for (ForeignKey fk : foreignKeys.getOrDefault(table, List.of())) {
            if (!fk.refTable().equals(table)) {
                visit(fk.refTable(), foreignKeys, done, visiting);
            }
        }
        visiting.remove(table);
        done.add(table);
    }

    /** 대조용 스키마 요약. 컬럼, 제약, 인덱스를 문자열 한 줄씩으로 정렬해 둔다. */
    private static List<String> snapshot(String database) throws SQLException {
        Set<String> lines = new TreeSet<>();
        try (Connection c = connect(database)) {
            lines.addAll(query(c, """
                    select 'column ' || table_name || '.' || column_name || ' ' || data_type || ' ' || udt_name
                           || ' null=' || is_nullable || ' default=' || coalesce(column_default, '-')
                           || ' len=' || coalesce(character_maximum_length::text, '-')
                    from information_schema.columns
                    where table_schema = 'public' and table_name <> '%s'""".formatted(HISTORY_TABLE)));
            lines.addAll(query(c, """
                    select 'constraint ' || cl.relname || '.' || con.conname || ' ' || pg_get_constraintdef(con.oid)
                    from pg_constraint con join pg_class cl on cl.oid = con.conrelid
                    where con.connamespace = 'public'::regnamespace and cl.relname <> '%s'""".formatted(HISTORY_TABLE)));
            lines.addAll(query(c, """
                    select 'index ' || tablename || '.' || indexname || ' ' || indexdef
                    from pg_indexes where schemaname = 'public' and tablename <> '%s'""".formatted(HISTORY_TABLE)));
        }
        return new ArrayList<>(lines);
    }

    private static List<String> query(Connection c, String sql) throws SQLException {
        List<String> result = new ArrayList<>();
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                result.add(rs.getString(1));
            }
        }
        return result;
    }
}
