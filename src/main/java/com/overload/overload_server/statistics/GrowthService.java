package com.overload.overload_server.statistics;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

import java.time.Clock;
import java.util.UUID;

@Service
@Transactional(transactionManager = "workoutTransactionManager", readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class GrowthService {
    private final GrowthRepository repository;
    private final StatisticsRepository owners;
    private final Clock clock;

    GrowthService(GrowthRepository repository, StatisticsRepository owners, ObjectProvider<Clock> clocks) {
        this.repository = repository;
        this.owners = owners;
        this.clock = clocks.getIfAvailable(Clock::systemUTC);
    }

    GrowthResponse.Search search(UUID owner, GrowthQuery query) {
        long generation = owners.generation(owner);
        var range = query.range(clock.instant());
        var rows = repository.search(owner, generation, query, range);
        return new GrowthResponse.Search(owner, Long.toString(generation), query.period(), range, query.search(),
                query.offset(), rows.stream().limit(50).toList(), rows.size() > 50 ? query.offset() + 50 : null);
    }

    GrowthResponse.History history(UUID owner, UUID standard, GrowthQuery query) {
        long generation = owners.generation(owner);
        var range = query.range(clock.instant());
        var rows = repository.points(owner, generation, standard, range, query.position(owner, generation, standard, range));
        if (rows.isEmpty() && !repository.hasApproval(owner, generation, standard))
            throw new StatisticsFailure(404, "GROWTH_EXERCISE_NOT_FOUND");
        var page = rows.stream().limit(100).toList();
        String next = null;
        if (rows.size() > 100) {
            var last = page.getLast();
            next = query.bookmark(owner, generation, standard, range, new GrowthQuery.Position(last.occurredAt(), last.id()));
        }
        return new GrowthResponse.History(owner, Long.toString(generation), query.period(), range, standard, page, next, repository.loadSemantics(standard));
    }
}
