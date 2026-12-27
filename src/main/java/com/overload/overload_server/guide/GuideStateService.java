package com.overload.overload_server.guide;

import com.overload.overload_server.account.PublicDemoAccount;
import com.overload.overload_server.security.AuthDeviceSessions;
import com.overload.overload_server.security.SessionReauthentication.SessionChanged;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class GuideStateService {
    private final JdbcTemplate jdbc;
    private final AuthDeviceSessions devices;

    GuideStateService(JdbcTemplate jdbc, AuthDeviceSessions devices) {
        this.jdbc = jdbc;
        this.devices = devices;
    }

    enum State {
        UNSEEN, SKIPPED, COMPLETED;

        State finish(State requested) {
            return switch (requested) {
                case COMPLETED -> COMPLETED;
                case SKIPPED -> this == COMPLETED ? COMPLETED : SKIPPED;
                case UNSEEN -> throw new IllegalArgumentException();
            };
        }
    }

    enum Guide {
        HOME("home_state"), ROUTINE("routine_state"), WORKOUT("workout_state"), RECORDS("records_state");

        final String column;

        Guide(String column) {
            this.column = column;
        }
    }

    enum Source { AUTO, MANUAL }

    record States(State home, State routine, State workout, State records) {
        private static final States EMPTY = new States(State.UNSEEN, State.UNSEEN, State.UNSEEN, State.UNSEEN);

        States finish(Guide guide, State requested) {
            return switch (guide) {
                case HOME -> new States(home.finish(requested), routine, workout, records);
                case ROUTINE -> new States(home, routine.finish(requested), workout, records);
                case WORKOUT -> new States(home, routine, workout.finish(requested), records);
                case RECORDS -> new States(home, routine, workout, records.finish(requested));
            };
        }
    }

    record View(UUID userId, States states) {}
    record Result(UUID userId, States states, boolean showReplayHint) {}
    private record Stored(States states, boolean claimed) {}

    View get(UUID owner) {
        requireEligible(owner);
        return jdbc.query("""
                SELECT g.user_id, g.home_state, g.routine_state, g.workout_state, g.records_state
                FROM users u LEFT JOIN user_guide_states g ON g.user_id = u.id
                WHERE u.id = ? AND NOT u.suspended AND NOT u.recovery_auth_locked
                """, (row, index) -> new View(owner, row.getObject("user_id") == null ? States.EMPTY : states(row)),
                owner).stream().findFirst().orElseThrow(SessionChanged::new);
    }

    @Transactional
    public Result patch(UUID owner, String sessionId, Guide guide, State requested, Source source) {
        requireEligible(owner);
        // Withdrawal and session replacement lock the account first. Concurrent guide writes can share this lock.
        if (jdbc.queryForList("SELECT id FROM users WHERE id = ? FOR KEY SHARE", UUID.class, owner).isEmpty()
                || !devices.hasMembership(sessionId, owner)) {
            throw new SessionChanged();
        }
        jdbc.update("INSERT INTO user_guide_states (user_id) VALUES (?) ON CONFLICT (user_id) DO NOTHING", owner);
        Stored current = jdbc.queryForObject("""
                SELECT home_state, routine_state, workout_state, records_state, replay_hint_claimed
                FROM user_guide_states WHERE user_id = ? FOR UPDATE
                """, (row, index) -> new Stored(states(row), row.getBoolean("replay_hint_claimed")), owner);

        States next = current.states().finish(guide, requested);
        boolean claim = source == Source.AUTO && !current.claimed();
        if (!next.equals(current.states())) {
            jdbc.update("UPDATE user_guide_states SET " + guide.column + " = ?, replay_hint_claimed = ? WHERE user_id = ?",
                    requested.name(), current.claimed() || claim, owner);
        } else if (claim) {
            jdbc.update("UPDATE user_guide_states SET replay_hint_claimed = TRUE WHERE user_id = ?", owner);
        }
        return new Result(owner, next, claim);
    }

    private static void requireEligible(UUID owner) {
        if (PublicDemoAccount.is(owner)) throw new AccessDeniedException("ACCESS_DENIED");
    }

    private static States states(ResultSet row) throws SQLException {
        return new States(State.valueOf(row.getString("home_state")), State.valueOf(row.getString("routine_state")),
                State.valueOf(row.getString("workout_state")), State.valueOf(row.getString("records_state")));
    }
}
