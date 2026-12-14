package com.overload.overload_server.routine;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationContext;

/** Fixture-side access to the same schedule commands used by the controller. */
public final class BaselineScheduleFixture {
    private BaselineScheduleFixture() { }

    public static void selectManufacturers(ApplicationContext app, UUID owner, long generation, Set<UUID> ids) {
        var service = app.getBean(ManufacturerPreferences.class);
        var previous = service.get(owner);
        var applied = service.save(owner, generation, Long.parseLong(previous.version()), false, ids);
        if (!Set.copyOf(applied.lockedIds()).equals(ids)) throw new IllegalStateException("Baseline manufacturer locks differ");
    }

    public static void apply(WeeklyScheduleService service, UUID owner, long generation, String zone,
                             String name, List<WeeklySchedule.Assignment> entries) {
        var view = service.read(owner);
        var preset = view.presets().stream().filter(p -> p.id().equals(view.activePresetId())).findFirst().orElseThrow();
        if (view.appliedScheduleVersion() != null || !preset.assignments().isEmpty()) {
            throw new IllegalStateException("Fixture requires a new weekly schedule");
        }
        var config = new WeeklySchedule.Configuration(generation, Long.parseLong(view.stateVersion()));
        service.rename(owner, preset.id(), new WeeklySchedule.Rename(config, Long.parseLong(preset.presetVersion()), name));
        var renamed = service.read(owner);
        var version = renamed.presets().stream().filter(p -> p.id().equals(preset.id())).findFirst().orElseThrow().presetVersion();
        service.edit(owner, preset.id(), new WeeklySchedule.Edit(config, Long.parseLong(version), zone, entries, null));
    }
}
