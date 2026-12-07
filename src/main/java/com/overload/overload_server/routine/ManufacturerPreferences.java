package com.overload.overload_server.routine;

import com.overload.overload_server.persistence.TransactionExecution;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.overload.overload_server.routine.RoutineFailure.Reason.*;

@Service
class ManufacturerPreferences {
    record View(UUID userId, String dataGeneration, String version, boolean useAll,
                List<UUID> selectedIds, List<UUID> lockedIds, Map<UUID, Long> routineCounts) { }
    private record Preference(boolean useAll, long version) { }

    private final JdbcTemplate jdbc;
    private final RoutineRepository routines;
    private final TransactionTemplate read;
    private final TransactionTemplate write;

    ManufacturerPreferences(JdbcTemplate jdbc, RoutineRepository routines,
            @Qualifier("workoutTransactionManager") PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.routines = routines;
        read = new TransactionTemplate(manager);
        read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        write = new TransactionTemplate(manager);
        write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    View get(UUID user) {
        return TransactionExecution.execute(read, () -> view(user, routines.generation(user, false)));
    }

    View save(UUID user, long generation, long expectedVersion, boolean all, Set<UUID> selected) {
        return TransactionExecution.execute(write, () -> {
            if (routines.lockOwnerForScheduleChange(user) != generation) throw new RoutineFailure(DATA_GENERATION_MISMATCH);
            View current = view(user, generation);
            if (Long.parseLong(current.version()) != expectedVersion) throw new RoutineFailure(MANUFACTURER_PREFERENCES_CONFLICT);
            if (!all && !selected.containsAll(current.lockedIds())) throw new RoutineFailure(MANUFACTURER_IN_USE);
            if (all && !selected.isEmpty()) throw new RoutineFailure(INVALID_REQUEST);
            var existing = jdbc.queryForList("SELECT id FROM manufacturer", UUID.class);
            if (!new HashSet<>(existing).containsAll(selected)) throw new RoutineFailure(INVALID_REQUEST);
            if (all == current.useAll() && selected.equals(Set.copyOf(current.selectedIds()))) return current;
            jdbc.update("""
                    INSERT INTO user_manufacturer_preferences(user_id,use_all,version) VALUES (?,?,1)
                    ON CONFLICT (user_id) DO UPDATE SET use_all=excluded.use_all,
                        version=user_manufacturer_preferences.version+1
                    """, user, all);
            jdbc.update("DELETE FROM user_selected_manufacturers WHERE user_id=?", user);
            addSelected(user, selected);
            return view(user, generation);
        });
    }

    // Called inside a routine write after taking the same exclusive owner lock as save().
    void includeAssigned(RoutineResponses.Detail routine) {
        if (preference(routine.userId()).useAll()) return;
        var assigned = new HashSet<UUID>();
        for (var placement : routine.weightPlacements()) {
            if (placement.manufacturerId() != null) assigned.add(placement.manufacturerId());
        }
        if (addSelected(routine.userId(), assigned)) {
            jdbc.update("UPDATE user_manufacturer_preferences SET version=version+1 WHERE user_id=?", routine.userId());
        }
    }

    private boolean addSelected(UUID user, Set<UUID> selected) {
        boolean changed = false;
        for (UUID manufacturer : selected) {
            changed |= jdbc.update("""
                    INSERT INTO user_selected_manufacturers(user_id,manufacturer_id) VALUES (?,?)
                    ON CONFLICT DO NOTHING
                    """, user, manufacturer) > 0;
        }
        return changed;
    }

    private Preference preference(UUID user) {
        return jdbc.query("SELECT use_all, version FROM user_manufacturer_preferences WHERE user_id=?",
                (row, index) -> new Preference(row.getBoolean(1), row.getLong(2)), user).stream().findFirst()
                .orElse(new Preference(true, 0));
    }

    private View view(UUID user, long generation) {
        Preference value = preference(user);
        var selected = value.useAll() ? List.<UUID>of() : jdbc.queryForList("""
                SELECT manufacturer_id FROM user_selected_manufacturers WHERE user_id=? ORDER BY manufacturer_id
                """, UUID.class, user);
        Map<UUID, Long> counts = jdbc.query("""
                SELECT w.manufacturer_id, COUNT(DISTINCT r.id)
                FROM routine_weight_placements w
                JOIN routines r ON (r.id,r.user_id,r.data_generation)=(w.routine_id,w.user_id,w.data_generation)
                WHERE r.user_id=? AND r.data_generation=? AND r.deleted_at IS NULL
                  AND w.deleted_at IS NULL AND w.manufacturer_id IS NOT NULL
                GROUP BY w.manufacturer_id
                ORDER BY w.manufacturer_id
                """, rows -> {
            var countsByManufacturer = new LinkedHashMap<UUID, Long>();
            while (rows.next()) countsByManufacturer.put(rows.getObject(1, UUID.class), rows.getLong(2));
            return countsByManufacturer;
        }, user, generation);
        return new View(user, Long.toString(generation), Long.toString(value.version()), value.useAll(), selected,
                List.copyOf(counts.keySet()), counts);
    }
}
