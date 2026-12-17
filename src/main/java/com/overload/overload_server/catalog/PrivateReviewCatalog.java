package com.overload.overload_server.catalog;

import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/** Loads the shipped catalog in the same transaction as private review initialization. */
public final class PrivateReviewCatalog {
    private PrivateReviewCatalog() { }

    public static void ensure(JdbcTemplate jdbc, String url) throws IOException {
        var store = new CatalogLoadStore(jdbc);
        var source = CatalogLoadSource.read(Path.of("data/catalog"));
        store.guardWrites();
        var target = store.target(url);
        if (source.version() != 6 || !"83".equals(target.flyway())) {
            throw new IllegalStateException("Expected the review catalog and V83");
        }
        var eligibility = CatalogLoadStore.eligibility(source, store.references());
        if (store.state().empty()) {
            store.write(List.copyOf(source.manufacturers().values()), List.copyOf(source.exercises().values()));
        }
        var saved = store.state();
        if (!source.exercises().equals(saved.exercises()) || !source.manufacturers().equals(saved.manufacturers())
                || !eligibility.equals(store.storedEligibility(source.exercises().keySet()))) {
            throw new IllegalStateException("Review catalog differs from the shipped source");
        }
    }
}

