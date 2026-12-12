package com.overload.overload_server.catalog;

import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

public final class BaselineCatalogFixture {
    private BaselineCatalogFixture() { }

    public static void requireCatalogDev(JdbcTemplate jdbc, String url, List<String> supportedSchemas) throws IOException {
        var store = new CatalogLoadStore(jdbc);
        store.guardWrites();
        var target = store.target(url);
        var source = CatalogLoadSource.read(Path.of("data/catalog"));
        var stored = store.state();
        if (!supportedSchemas.contains(target.flyway()) || source.version() != 6
                || !source.exercises().equals(stored.exercises()) || !source.manufacturers().equals(stored.manufacturers())) {
            throw new IllegalArgumentException("Expected Flyway " + supportedSchemas + " and the unchanged v6 catalog");
        }
    }

    public static void load(JdbcTemplate jdbc) throws IOException {
        var store = new CatalogLoadStore(jdbc);
        var source = CatalogLoadSource.read(Path.of("data/catalog"));
        if (source.version() != 6 || !store.state().empty()) throw new IllegalStateException("Expected a new v6 fixture catalog");
        var eligibility = CatalogLoadStore.eligibility(source, store.references());
        store.write(List.copyOf(source.manufacturers().values()), List.copyOf(source.exercises().values()));
        if (!eligibility.equals(store.storedEligibility(source.exercises().keySet()))) {
            throw new IllegalStateException("Loaded catalog eligibility differs from source");
        }
    }
}
