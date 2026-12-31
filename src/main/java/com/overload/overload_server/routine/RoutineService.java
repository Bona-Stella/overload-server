package com.overload.overload_server.routine;

import com.overload.overload_server.account.PublicDemoAccount;
import com.overload.overload_server.persistence.TransactionExecution;
import com.overload.overload_server.catalog.StandardExercise;
import com.overload.overload_server.workout.CombinationMemoService;
import com.overload.overload_server.workout.CombinationMemoService.Combination;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import static com.overload.overload_server.routine.RoutineFailure.Reason.*;

@Service
public class RoutineService {
	private final RoutineRepository repository;
	private final RoutinePlanHistory history;
	private final WeeklyScheduleService schedules;
	private final Clock clock;
	private final CombinationMemoService memos;
	private final RoutineFileProof fileProof;
	private final ManufacturerPreferences manufacturerPreferences;
	private final TransactionTemplate writes;
	private final TransactionTemplate reads;
	RoutineService(RoutineRepository repository, RoutinePlanHistory history, WeeklyScheduleService schedules, ObjectProvider<Clock> clocks,
			CombinationMemoService memos, RoutineFileProof fileProof, ManufacturerPreferences manufacturerPreferences,
			@Qualifier("workoutTransactionManager") PlatformTransactionManager manager) {
		this.repository = repository; this.history = history; this.schedules = schedules; this.clock = clocks.getIfAvailable(Clock::systemUTC);
		this.memos = memos; this.fileProof = fileProof; this.manufacturerPreferences = manufacturerPreferences;
		writes = new TransactionTemplate(manager);
		writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
		reads = new TransactionTemplate(manager); reads.setReadOnly(true);
		reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
	}
	public RoutineResponses.Listing list(UUID user) {
		return TransactionExecution.execute(reads, () -> {
			long generation = repository.generation(user, false);
			return new RoutineResponses.Listing(user, Long.toString(generation), repository.list(user, generation), repository.resetGeneration(user));
		});
	}
	public RoutineResponses.Detail detail(UUID user, UUID id, boolean removed) {
		return TransactionExecution.execute(reads, () -> {
			var routine = active(repository.find(user, repository.generation(user, false), id, false));
			return response(routine, removed);
		});
	}
	/** Reads several active routines together; the result keeps the requested order. */
	public Map<UUID, RoutineResponses.Detail> details(UUID user, Collection<UUID> ids) {
		return TransactionExecution.execute(reads, () -> details(user, repository.generation(user, false), ids));
	}
	public RoutineResponses.Detail create(UUID user, RoutineRequests.Create request) {
		return TransactionExecution.execute(writes, () -> {
			owner(user, request.dataGeneration());repository.requireGeneralWrite(user,request.dataGeneration());
			return createInTransaction(user, request, clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS));
		});
	}

	private RoutineResponses.Detail createInTransaction(UUID user, RoutineRequests.Create request, Instant now) {
		if (repository.occupied("routines", request.id())) throw new RoutineFailure(ROUTINE_ID_CONFLICT);
		var routine = Routine.create(request.id(), user, request.dataGeneration(), request.name(), now);
		routine.tag = request.tag();
		repository.insert(routine);
		apply(routine, request.weightPlacements(), request.cardioPlacements(), List.of(), now);
		repository.flush();
		var result = response(routine, false);
		manufacturerPreferences.includeAssigned(result);
		history.record(result, now, false);
		return result;
	}

	byte[] exportFile(UUID user, RoutineFile.Export request) {
		// The demo file carries the sample routines only. Its equipment memos stay in the app.
		if (request.includeEquipmentMemos() && PublicDemoAccount.is(user)) throw new AccessDeniedException("ACCESS_DENIED");
		var file = TransactionExecution.execute(reads, () -> {
			long generation = repository.generation(user, false);
			if (generation != request.generation()) throw new RoutineFailure(DATA_GENERATION_MISMATCH);
			var entries = details(user, generation, request.routineIds()).values().stream()
					.map(RoutineFile.Entry::from).toList();
			List<RoutineFile.Memo> equipmentMemos = request.includeEquipmentMemos()
					? exportMemos(user, generation, entries) : null;
			return new RoutineFile(RoutineFile.FORMAT, RoutineFile.VERSION, entries, equipmentMemos, null);
		});
		if (file.equipmentMemos() != null && !file.equipmentMemos().isEmpty()) file = file.withProof(fileProof.sign(user, file));
		byte[] bytes = file.bytes();
		if (bytes.length > RoutineFile.MAX_EXPORT_BYTES) throw new RoutineFailure(ROUTINE_FILE_TOO_LARGE);
		return bytes;
	}

	private List<RoutineFile.Memo> exportMemos(UUID user, long generation, List<RoutineFile.Entry> entries) {
		var combinations = new LinkedHashSet<Combination>();
		for (var entry : entries) entry.weightPlacements().forEach(weight -> combinations.add(weight.combination()));
		var texts = memos.confirmedTexts(user, generation, combinations);
		return combinations.stream().filter(texts::containsKey).map(combination -> new RoutineFile.Memo(
				combination.exerciseId(), combination.manufacturerId(), combination.loadType(), texts.get(combination))).toList();
	}

	RoutineFile.Imported importFile(UUID user, RoutineFile.Import request) {
		String hash = RoutineFileProof.requestHash(request.file());
		return TransactionExecution.execute(writes, () -> {
			// Serialize imports and keep the current generation fixed through the V49 conditional inserts.
			long generation = repository.lockOwnerForScheduleChange(user);
			if (generation != request.generation()) throw new RoutineFailure(DATA_GENERATION_MISMATCH);
			var previous = repository.importRequest(user, generation, request.requestId());
			if (previous.isPresent()) {
				if (!previous.get().hash().equals(hash)) throw new RoutineFailure(ROUTINE_IMPORT_REQUEST_CONFLICT);
				return previous.get().result();
			}
			repository.requireGeneralWrite(user, generation);
			Instant now = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
			var routineIds = request.creates().stream().map(create -> createInTransaction(user, create, now).id()).toList();
			var result = restoreMemos(user, generation, request.file(), routineIds, now);
			repository.recordImport(routineIds.getFirst(), request.requestId(), hash, result);
			return result;
		});
	}

	private RoutineFile.Imported restoreMemos(UUID user, long generation, RoutineFile file, List<UUID> ids, Instant now) {
		var equipmentMemos = file.equipmentMemos();
		if (equipmentMemos == null || equipmentMemos.isEmpty()) {
			return new RoutineFile.Imported(ids, RoutineFile.MemoStatus.NOT_INCLUDED, 0, 0);
		}
		if (!fileProof.verifies(user, file)) {
			return new RoutineFile.Imported(ids, RoutineFile.MemoStatus.SKIPPED_UNVERIFIED, 0, 0);
		}

		int restored = 0;
		for (var memo : equipmentMemos) {
			if (memos.restoreIfAbsent(user, generation, memo.combination(), memo.text(), now)) restored++;
		}
		return new RoutineFile.Imported(ids, RoutineFile.MemoStatus.VERIFIED, restored, equipmentMemos.size() - restored);
	}

	public RoutineResponses.Detail update(UUID user, UUID id, RoutineRequests.Update request) {
		return TransactionExecution.execute(writes, () -> {
			if(repository.lockOwnerForScheduleChange(user)!=request.dataGeneration())throw new RoutineFailure(DATA_GENERATION_MISMATCH);
			repository.requireGeneralWrite(user,request.dataGeneration());
			var routine = active(repository.find(user, request.dataGeneration(), id, true));
			version(routine, request.expectedVersion());
			Instant now = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS); boolean renamed = !routine.name.equals(request.name()) || request.tagProvided() && !Objects.equals(routine.tag,request.tag());
			if(request.tagProvided())routine.tag=request.tag();
			routine.name = request.name();
			boolean changed = apply(routine, request.weightPlacements(), request.cardioPlacements(), request.weightApprovals(), now);
			if (renamed || changed) routine.changed(now);
			repository.flush();
			var result = response(routine, false);
			if (changed) manufacturerPreferences.includeAssigned(result);
			if (renamed || changed) history.record(result, now, false);
			return result;
		});
	}
	public void delete(UUID user, UUID id, RoutineRequests.Delete request) {
		TransactionExecution.execute(writes, () -> {
			if(repository.lockOwnerForScheduleChange(user)!=request.dataGeneration())throw new RoutineFailure(DATA_GENERATION_MISMATCH);
			repository.requireGeneralWrite(user,request.dataGeneration());
			var routine = repository.find(user, request.dataGeneration(), id, true);
			if (routine.deletedAt == null) {
				version(routine, request.expectedVersion());
				repository.requireEditableSource(user,request.dataGeneration(),id);
				deleteValidated(user, request.dataGeneration(), List.of(routine));
			}
			return null;
		});
	}
	public void bulkDelete(UUID user, RoutineRequests.BulkDelete request) {
		TransactionExecution.execute(writes, () -> {
			long generation = request.dataGeneration();
			owner(user, generation);
			var live = new ArrayList<Routine>();
			for (var target : request.routines()) {
				var routine = repository.find(user, generation, target.id(), true);
				if (routine.deletedAt == null) {
					version(routine, target.expectedVersion());
					live.add(routine);
				} else if (routine.version - 1 != target.expectedVersion()) {
					throw new RoutineFailure(ROUTINE_VERSION_CONFLICT);
				}
			}
			if (live.isEmpty()) return null; // The requested versions have already been deleted.
			if (live.size() != request.routines().size()) throw new RoutineFailure(ROUTINE_VERSION_CONFLICT);
			repository.requireGeneralWrite(user, generation);
			for (var routine : live) repository.requireEditableSource(user, generation, routine.id);
			deleteValidated(user, generation, live);
			return null;
		});
	}
	private void deleteValidated(UUID user, long generation, List<Routine> routines) {
		var now = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
		for (var routine : routines) {
			routine.deletedAt = now;
			routine.changed(now);
		}
		repository.flush();
		for (var routine : routines) history.record(response(routine, false), now, true);
		schedules.removeRoutines(user, generation, routines.stream().map(routine -> routine.id).collect(Collectors.toSet()), now);
	}
	private void owner(UUID user, long expected) {
		if (repository.lockOwnerForScheduleChange(user) != expected) throw new RoutineFailure(DATA_GENERATION_MISMATCH);
	}
	private static Routine active(Routine value) {
		if (value.deletedAt != null) throw new RoutineFailure(ROUTINE_NOT_FOUND); return value;
	}
	private static void version(Routine value, long expected) {
		if (value.version != expected) throw new RoutineFailure(ROUTINE_VERSION_CONFLICT);
	}

	/** Only walks submitted/existing placements, never the number of planned sets or repetitions. */
	private boolean apply(Routine routine, List<RoutineRequests.Weight> weights, List<RoutineRequests.Cardio> cardio,
			List<RoutineRequests.Approval> approvals, Instant now) {
		var oldWeights = repository.weights(routine);
		var oldCardio = repository.cardio(routine);
		var weightById = oldWeights.stream().collect(Collectors.toMap(value -> value.id, value -> value));
		var cardioById = oldCardio.stream().collect(Collectors.toMap(value -> value.id, value -> value));
		var changedWeights = new HashSet<UUID>(); var changedCardio = new HashSet<UUID>();
		var definitions = new HashSet<UUID>();
		for (int i = 0; i < weights.size(); i++) {
			var input = weights.get(i); var old = weightById.get(input.id());
			placement(input.mode(), old == null, old != null && old.deletedAt != null);
			if (input.mode() == RoutineRequests.Mode.NEW) {
				available(input.id()); definitions.add(input.standardExerciseId()); changedWeights.add(input.id());
			} else {
				if (!old.matchesEquipment(input)) throw new RoutineFailure(INVALID_REQUEST);
				definitions.add(old.standardExerciseId);
				if (old.differs(input, i)) changedWeights.add(input.id());
			}
		}
		for (int i = 0; i < cardio.size(); i++) {
			var input = cardio.get(i); var old = cardioById.get(input.id());
			placement(input.mode(), old == null, old != null && old.deletedAt != null);
            if (old == null) {
                if (!repository.selectableCardio(input.plan())) throw new RoutineFailure(INVALID_REQUEST);
            } else if (!input.plan().sameCardioIdentity(old.plan())) {
                throw new RoutineFailure(INVALID_REQUEST);
            }
			if (input.mode() == RoutineRequests.Mode.NEW) { available(input.id()); changedCardio.add(input.id()); }
			else if (old.differs(input, i)) changedCardio.add(input.id());
		}
		var exercises = repository.exercises(routine.userId, routine.dataGeneration, definitions, true);
		if (definitions.stream().anyMatch(id -> !exercises.containsKey(id))) throw new RoutineFailure(EXERCISE_NOT_FOUND);
		for (var input : weights) {
			var old = weightById.get(input.id());
			var exercise = exercises.get(input.mode() == RoutineRequests.Mode.NEW ? input.standardExerciseId() : old.standardExerciseId);
			if (input.mode() == RoutineRequests.Mode.NEW && !exercise.isSelectableForSetsReps()) throw new RoutineFailure(EXERCISE_NOT_FOUND);
			if (!exercise.getLoadSemantics().allows(input.loadType())) throw new RoutineFailure(INVALID_REQUEST);
			if (input.manufacturerId() != null && !repository.manufacturerAvailable(input.manufacturerId(), old != null)) throw new RoutineFailure(INVALID_REQUEST);
		}
		var weightIds = weights.stream().map(RoutineRequests.Weight::id).collect(Collectors.toSet());
		var cardioIds = cardio.stream().map(RoutineRequests.Cardio::id).collect(Collectors.toSet());
		boolean removed = oldWeights.stream().anyMatch(p -> p.deletedAt == null && !weightIds.contains(p.id))
				|| oldCardio.stream().anyMatch(p -> p.deletedAt == null && !cardioIds.contains(p.id));
		boolean changed = removed || !changedWeights.isEmpty() || !changedCardio.isEmpty();
		// Approval-only and metadata/no-op writes keep their existing semantics.
		if (changed) repository.requireEditableSource(routine.userId,routine.dataGeneration,routine.id);
		for (var value : oldWeights) if (value.deletedAt == null && !weightIds.contains(value.id)) { value.deletedAt = now; value.updatedAt = now; }
		for (var value : oldCardio) if (value.deletedAt == null && !cardioIds.contains(value.id)) { value.deletedAt = now; value.updatedAt = now; }
		if (removed) repository.flush();
		if (changed) {
			// Vacate final positions before inserts/restores/swaps. Deleted rows do not occupy the partial index.
			stageWeights(oldWeights, weights.size()); stageCardio(oldCardio, cardio.size()); repository.flush();
			for (int i = 0; i < weights.size(); i++) {
				var input = weights.get(i); var value = weightById.get(input.id());
				if (value == null) { value = RoutineWeightPlacement.create(routine, input, i, now); repository.insert(value); weightById.put(value.id, value); }
				else {
					value.position = i;
					if (changedWeights.contains(value.id)) value.apply(input, i, now);
				}
			}
			for (int i = 0; i < cardio.size(); i++) {
				var input = cardio.get(i); var value = cardioById.get(input.id());
				if (value == null) repository.insert(RoutineCardioPlacement.create(routine, input, i, now));
				else { value.position = i; if (changedCardio.contains(value.id)) value.apply(input.plan(), i, now); }
			}
		}
		for (var approval : approvals) {
			var value = weightById.get(approval.placementId());
			if (value == null || value.deletedAt != null || !weightIds.contains(value.id)) throw new RoutineFailure(PLACEMENT_NOT_FOUND);
			if (value.approvedWeight.compareTo(approval.nextApprovedWeightKg()) != 0) {
				repository.insert(ProgressChangeEvent.create(routine, value, exercises.get(value.standardExerciseId).getName(), approval, now));
				value.approvedWeight = approval.nextApprovedWeightKg(); value.updatedAt = now; changed = true;
			}
		}
		return changed;
	}
	private void available(UUID id) {
		if (repository.occupied("routine_weight_placements", id) || repository.occupied("routine_cardio_placements", id)) throw new RoutineFailure(PLACEMENT_ID_CONFLICT);
	}
	private static void placement(RoutineRequests.Mode mode, boolean missing, boolean deleted) {
		if (mode == RoutineRequests.Mode.NEW) { if (!missing) throw new RoutineFailure(PLACEMENT_ID_CONFLICT); }
		else {
			if (missing) throw new RoutineFailure(PLACEMENT_NOT_FOUND);
			if ((mode == RoutineRequests.Mode.RESTORE) != deleted) throw new RoutineFailure(PLACEMENT_STATE_CONFLICT);
		}
	}
	private static int temporaryBase(int maximum, int desiredCount, int activeCount) {
		long base = Math.max((long)maximum + 1, desiredCount);
		if (base + activeCount > Integer.MAX_VALUE) throw new RoutineFailure(WRITE_CONFLICT);
		return (int)base;
	}
	private static void stageWeights(List<RoutineWeightPlacement> values, int desiredCount) {
		var active = values.stream().filter(value -> value.deletedAt == null).toList();
		int next = temporaryBase(active.stream().mapToInt(value -> value.position).max().orElse(-1), desiredCount, active.size());
		for (var value : active) value.position = next++;
	}
	private static void stageCardio(List<RoutineCardioPlacement> values, int desiredCount) {
		var active = values.stream().filter(value -> value.deletedAt == null).toList();
		int next = temporaryBase(active.stream().mapToInt(value -> value.position).max().orElse(-1), desiredCount, active.size());
		for (var value : active) value.position = next++;
	}
	private Map<UUID, RoutineResponses.Detail> details(UUID user, long generation, Collection<UUID> ids) {
		var routines = repository.findAll(user, generation, ids);
		var weights = repository.activeWeights(user, generation, ids);
		var cardio = repository.activeCardio(user, generation, ids);
		var definitions = definitions(user, generation, weights.values().stream().flatMap(List::stream).toList());
		var result = new LinkedHashMap<UUID, RoutineResponses.Detail>();
		for (var id : ids) {
			var routine = routines.get(id);
			if (routine == null) throw new RoutineFailure(ROUTINE_NOT_FOUND);
			result.put(id, response(active(routine), weights.getOrDefault(id, List.of()), cardio.getOrDefault(id, List.of()), definitions));
		}
		return result;
	}
	private Map<UUID, StandardExercise> definitions(UUID user, long generation, List<RoutineWeightPlacement> weights) {
		return repository.exercises(user, generation, weights.stream().map(value -> value.standardExerciseId).collect(Collectors.toSet()), false);
	}
	private RoutineResponses.Detail response(Routine routine, boolean removed) {
		var weights = repository.weights(routine).stream().filter(value -> (value.deletedAt != null) == removed).toList();
		var cardio = repository.cardio(routine).stream().filter(value -> (value.deletedAt != null) == removed).toList();
		return response(routine, weights, cardio, definitions(routine.userId, routine.dataGeneration, weights));
	}
	private static RoutineResponses.Detail response(Routine routine, List<RoutineWeightPlacement> weights,
			List<RoutineCardioPlacement> cardio, Map<UUID, StandardExercise> definitions) {
		var weightResponses = weights.stream().map(value -> new RoutineResponses.Weight(value.id, value.standardExerciseId,
				definitions.get(value.standardExerciseId).getName(), value.manufacturerId, value.loadType, value.setCount, value.minReps, value.maxReps,
				RoutineResponses.decimal(value.initialWeight), RoutineResponses.decimal(value.approvedWeight), value.deletedAt, definitions.get(value.standardExerciseId).getLoadSemantics())).toList();
		return new RoutineResponses.Detail(routine.userId, Long.toString(routine.dataGeneration), routine.id, Long.toString(routine.version),
				routine.name, weightResponses, cardio.stream().map(RoutineResponses::cardio).toList(),routine.tag,routine.createdAt);
	}
}
