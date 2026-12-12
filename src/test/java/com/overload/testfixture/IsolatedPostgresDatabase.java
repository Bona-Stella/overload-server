package com.overload.testfixture;

import org.testcontainers.postgresql.PostgreSQLContainer;

import java.net.URI;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;

/** A per-case database inside a class-owned Testcontainers PostgreSQL. */
public final class IsolatedPostgresDatabase implements AutoCloseable {
    private final PostgreSQLContainer container;
    private final String name = "overload_case_" + UUID.randomUUID().toString().replace("-", "");

    public static IsolatedPostgresDatabase empty(PostgreSQLContainer container) throws SQLException {
        return new IsolatedPostgresDatabase(container, "template0");
    }

    public static IsolatedPostgresDatabase fromContainerDatabase(PostgreSQLContainer container) throws SQLException {
        return new IsolatedPostgresDatabase(container, container.getDatabaseName());
    }

    private IsolatedPostgresDatabase(PostgreSQLContainer container, String template) throws SQLException {
        if (!container.isRunning() || !template.matches("[a-z0-9_]+")) {
            throw new IllegalArgumentException("An active isolated container and a simple template name are required");
        }
        this.container = container;
        execute("CREATE DATABASE " + name + " TEMPLATE " + template);
    }

    public String jdbcUrl() {
        var original = URI.create(container.getJdbcUrl().substring("jdbc:".length()));
        return "jdbc:" + original.resolve("/" + name);
    }

    @Override
    public void close() throws SQLException {
        execute("DROP DATABASE " + name);
    }

    private void execute(String sql) throws SQLException {
        try (var connection = DriverManager.getConnection(container.getJdbcUrl(), container.getUsername(), container.getPassword());
             var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
