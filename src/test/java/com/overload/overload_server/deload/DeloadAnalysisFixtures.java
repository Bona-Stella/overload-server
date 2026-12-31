package com.overload.overload_server.deload;

import org.springframework.context.ApplicationContext;
import java.time.Instant;
import java.util.UUID;

/** Starts an account's analysis at a chosen past instant. */
final class DeloadAnalysisFixtures {
    private DeloadAnalysisFixtures() { }

    // The database accepts a start later than the sign-up only under this reason.
    static void begin(ApplicationContext app, UUID owner, long generation, Instant at) {
        var repository = app.getBean(DeloadAnalysisRepository.class);
        repository.append(owner, generation, new DeloadAnalysisState(0, true, 0, at, at, repository.scheduleZone(owner, generation), "ADOPTED_INITIAL"));
    }
}
