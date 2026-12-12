package com.overload.overload_server.catalog;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

@Tag("postgres")
@Testcontainers
class CatalogLoadIntegrationTests {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine")
            .withDatabaseName("overload_catalog_dev").withUsername("catalog_test").withPassword(UUID.randomUUID().toString());

    @TempDir Path sandbox;

    @Test
    void validatesPlansRollsBackReplaysAndProtectsCatalogVersions() throws Exception {
        var db = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(db).load().migrate();
        var jdbc = new JdbcTemplate(db);
        var env = sandbox.resolve(".env.catalog-dev");
        Files.writeString(env, String.join("\n", "POSTGRES_DB=overload_catalog_dev",
                "POSTGRES_PORT=" + POSTGRES.getMappedPort(5432), "POSTGRES_USER=" + POSTGRES.getUsername(),
                "POSTGRES_PASSWORD=" + POSTGRES.getPassword()));
        var original = Path.of("data/catalog");
        var source = sandbox.resolve("source");
        Files.createDirectory(source);
        var makers = Files.readString(original.resolve(CatalogLoadSource.MAKERS));
        var exercises = Files.readString(original.resolve(CatalogLoadSource.EXERCISES));
        writeSource(source, makers, exercises);

        assertThat(command("validate", env, source).get("selectable").asInt()).isEqualTo(134);
        var firstPlan = command("plan", env, source);
        assertThat(firstPlan.at("/counts/NEW").asInt()).isEqualTo(177);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM standard_exercise", Integer.class)).isZero();
        assertThatThrownBy(() -> command("apply", env, source, "--expect=" + "0".repeat(64)))
                .hasMessageContaining("stale");

        jdbc.execute("ALTER TABLE exercise_muscle ADD CONSTRAINT test_failure CHECK (primary_order IS NULL)");
        assertThatThrownBy(() -> command("apply", env, source, token(firstPlan)))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM standard_exercise", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM manufacturer", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM exercise_alias", Integer.class)).isZero();
        jdbc.execute("ALTER TABLE exercise_muscle DROP CONSTRAINT test_failure");

        assertThat(command("apply", env, source, token(firstPlan)).get("result").asString()).isEqualTo("APPLIED");
        var times = jdbc.queryForList("SELECT id, updated_at FROM standard_exercise ORDER BY id");
        var replay = command("plan", env, source);
        assertThat(replay.at("/counts/IDENTICAL").asInt()).isEqualTo(177);
        assertThat(command("apply", env, source, token(replay)).get("result").asString()).isEqualTo("NO_CHANGE");
        assertThat(jdbc.queryForList("SELECT id, updated_at FROM standard_exercise ORDER BY id")).isEqualTo(times);

        writeSource(source, makers.replace("\"catalogVersion\": 6", "\"catalogVersion\": 6, \"catalogVersion\": 6"), exercises);
        assertThatThrownBy(() -> command("validate", env, source)).isInstanceOf(RuntimeException.class);
        writeSource(source, makers, exercises.replaceFirst("d3200000-[0-9a-f-]{27}", "e0000000-0000-4000-8000-000000000001"));
        assertThatThrownBy(() -> command("validate", env, source)).hasMessageContaining("Unknown muscle");
        writeSource(source, makers + "\n", exercises);
        assertThat(command("plan", env, source).at("/counts/CONFLICT").asInt()).isPositive();

        var nextMakers = makers.replace("\"catalogVersion\": 6", "\"catalogVersion\": 7")
                .replaceFirst("(\"name\": \"[^\"]+)\"", "$1 sample\"");
        var nextExercises = exercises.replace("\"catalogVersion\": 6", "\"catalogVersion\": 7");
        writeSource(source, nextMakers, nextExercises.replaceFirst("RESISTANCE", "ASSISTANCE"));
        String prior = "--prior=" + original;
        assertThat(command("plan", env, source, prior).at("/counts/CONFLICT").asInt()).isPositive();
        writeSource(source, nextMakers, nextExercises);
        var next = command("plan", env, source, prior);
        assertThat(next.at("/counts/UPDATE").asInt()).isEqualTo(1);
        assertThat(command("apply", env, source, prior, token(next)).get("changed").asInt()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users", Integer.class)).isZero();
    }

    private static String token(JsonNode plan) {
        return "--expect=" + plan.get("confirmation").asString();
    }

    private static JsonNode command(String mode, Path env, Path source, String... extra) throws Exception {
        var args = new ArrayList<>(java.util.List.of(mode, "--env-file=" + env, "--source=" + source));
        args.addAll(java.util.List.of(extra));
        // The CLI supplies Git metadata; the fixture supplies stable provenance for its synthetic source.
        return CatalogLoadCommand.run(directory -> new CatalogLoadCommand.Revision("1".repeat(40), true), args.toArray(String[]::new));
    }

    private static void writeSource(Path source, String makers, String exercises) throws Exception {
        Files.writeString(source.resolve(CatalogLoadSource.MAKERS), makers);
        Files.writeString(source.resolve(CatalogLoadSource.EXERCISES), exercises);
    }
}
