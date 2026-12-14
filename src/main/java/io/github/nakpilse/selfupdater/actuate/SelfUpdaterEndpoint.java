package io.github.nakpilse.selfupdater.actuate;

import io.github.nakpilse.selfupdater.UpdateManager;
import io.github.nakpilse.selfupdater.UpdateResult;
import io.github.nakpilse.selfupdater.manifest.UpdateManifest;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.actuate.endpoint.annotation.Selector;
import org.springframework.boot.actuate.endpoint.annotation.WriteOperation;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * {@code /actuator/selfupdate}. GET returns status. POST {@code /actuator/selfupdate/{check|prepare|update|rollback}}.
 * Rollback restores the most recent install.
 * Not exposed over HTTP unless you add it to {@code management.endpoints.web.exposure.include}; secure it.
 */
@Endpoint(id = "selfupdate")
public class SelfUpdaterEndpoint {

    private final UpdateManager manager;

    public SelfUpdaterEndpoint(UpdateManager manager) {
        this.manager = manager;
    }

    @ReadOperation
    public Map<String, Object> status() {
        return manager.status();
    }

    @WriteOperation
    public Map<String, Object> run(@Selector String action) {
        Map<String, Object> out = new LinkedHashMap<>();
        switch (action == null ? "" : action.toLowerCase()) {
            case "check" -> {
                Optional<UpdateManifest> m = manager.check();
                out.put("updateAvailable", m.isPresent());
                out.put("currentVersion", manager.currentVersion());
                m.ifPresent(x -> {
                    out.put("version", x.version());
                    out.put("releaseNotes", x.releaseNotes());
                });
            }
            case "prepare" -> put(out, manager.prepare());
            case "update" -> put(out, manager.update());
            case "rollback" -> put(out, manager.rollback(null));
            default -> out.put("error", "action must be one of check, prepare, update, rollback");
        }
        return out;
    }

    private static void put(Map<String, Object> out, UpdateResult r) {
        out.put("outcome", r.outcome().name());
        out.put("version", r.version());
        out.put("backupId", r.backupId());
        out.put("message", r.message());
    }
}
