package io.github.nakpilse.selfupdater.boot;

import io.github.nakpilse.selfupdater.SelfUpdaterProperties;
import io.github.nakpilse.selfupdater.UpdaterPaths;
import io.github.nakpilse.selfupdater.install.Installer;
import io.github.nakpilse.selfupdater.install.Journal;
import io.github.nakpilse.selfupdater.state.StateStore;
import io.github.nakpilse.selfupdater.state.UpdateState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.Ordered;

import java.nio.file.Files;
import java.util.Optional;

/**
 * Runs very early in every start (registered in {@code META-INF/spring.factories}, before any bean is created):
 * <ul>
 *   <li>If a previous install was interrupted half-way (crash, power loss), the backup is restored.</li>
 *   <li>If a freshly installed version has failed to reach "ready" {@code restart.max-failed-starts} times,
 *       the previous version is restored and this start is aborted so the supervisor starts the old version.</li>
 *   <li>When the application becomes ready, the new version is confirmed.</li>
 * </ul>
 */
public class BootGuard implements ApplicationListener<ApplicationEvent>, Ordered {

    private static final Logger log = LoggerFactory.getLogger(BootGuard.class);

    private StateStore store;

    @Override
    public void onApplicationEvent(ApplicationEvent event) {
        try {
            if (event instanceof ApplicationEnvironmentPreparedEvent e) {
                SelfUpdaterProperties p = Binder.get(e.getEnvironment())
                        .bindOrCreate("self-updater", SelfUpdaterProperties.class);
                if (p.isEnabled()) onStarting(p);
            } else if (event instanceof ApplicationReadyEvent && store != null) {
                UpdateState s = store.load();
                if (s.pendingVersion() != null) {
                    store.save(s.confirmed());
                    log.info("Update {} started successfully and is now confirmed", s.pendingVersion());
                }
            }
        } catch (BootGuardRollbackException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.warn("Self-updater boot guard skipped: {}", ex.toString());
        }
    }

    private void onStarting(SelfUpdaterProperties p) {
        UpdaterPaths paths = UpdaterPaths.from(p);
        if (!Files.exists(paths.stateFile()) && !Files.isDirectory(paths.backups())) return;
        store = new StateStore(paths.stateFile());
        Installer installer = new Installer(paths);
        try {
            Optional<Journal> latest = installer.latestActive();
            if (latest.isPresent() && latest.get().status() == Journal.Status.IN_PROGRESS) {
                Journal j = latest.get();
                log.warn("Found interrupted install of {}; restoring {}", j.to(), j.from());
                installer.rollback(j);
                store.save(store.load().rolledBackTo(j.from()).withError("Interrupted install of " + j.to() + " rolled back"));
                return;
            }
            UpdateState s = store.load();
            int max = p.getRestart().getMaxFailedStarts();
            if (s.pendingVersion() == null || max <= 0) return;
            if (s.failedStarts() >= max) {
                Optional<Journal> j = s.pendingBackupId() == null ? Optional.empty() : installer.find(s.pendingBackupId());
                if (j.isPresent() && j.get().status() == Journal.Status.COMPLETE) {
                    installer.rollback(j.get());
                    store.save(store.load().rolledBackTo(j.get().from())
                            .withError("Version " + s.pendingVersion() + " failed to start " + s.failedStarts()
                                    + " times and was rolled back"));
                    throw new BootGuardRollbackException("Version " + s.pendingVersion() + " failed to start "
                            + s.failedStarts() + " times; restored " + j.get().from()
                            + ". Aborting this start so the previous version can be started.");
                }
                store.save(s.confirmed());
                return;
            }
            store.save(s.withFailedStarts(s.failedStarts() + 1));
        } catch (BootGuardRollbackException ex) {
            throw ex;
        } catch (Exception ex) {
            log.error("Self-updater boot guard failed: {}", ex.toString());
        }
    }

    @Override
    public int getOrder() {
        // after ConfigDataEnvironmentPostProcessor has loaded application.yml (it runs at HIGHEST_PRECEDENCE + 10)
        return Ordered.HIGHEST_PRECEDENCE + 20;
    }

    /** Aborts startup after an automatic rollback. */
    public static class BootGuardRollbackException extends IllegalStateException {
        public BootGuardRollbackException(String message) {
            super(message);
        }
    }
}
