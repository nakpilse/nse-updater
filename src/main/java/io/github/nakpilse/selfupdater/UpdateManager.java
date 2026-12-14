package io.github.nakpilse.selfupdater;

import io.github.nakpilse.selfupdater.install.Installer;
import io.github.nakpilse.selfupdater.install.Journal;
import io.github.nakpilse.selfupdater.internal.Versions;
import io.github.nakpilse.selfupdater.manifest.ManifestParser;
import io.github.nakpilse.selfupdater.manifest.UpdateManifest;
import io.github.nakpilse.selfupdater.restart.RestartStrategy;
import io.github.nakpilse.selfupdater.source.UpdateSource;
import io.github.nakpilse.selfupdater.stage.StagedUpdate;
import io.github.nakpilse.selfupdater.stage.StagingService;
import io.github.nakpilse.selfupdater.state.StateStore;
import io.github.nakpilse.selfupdater.state.UpdateState;
import io.github.nakpilse.selfupdater.validate.UpdateValidator;
import io.github.nakpilse.selfupdater.validate.ValidationContext;
import io.github.nakpilse.selfupdater.verify.SignatureVerifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Entry point. Inject it and call {@link #update()} (or let the scheduler do it).
 *
 * <p>Pipeline: fetch manifest → verify signature → download → verify size + SHA-256 → stage in an isolated copy →
 * run validators (checksums, archives, optional test launch, your own) → back up → atomic swap → verify → restart.
 * Any failure before the swap leaves production untouched; any failure during the swap restores the backup.
 */
public class UpdateManager {

    private static final Logger log = LoggerFactory.getLogger(UpdateManager.class);

    private final SelfUpdaterProperties properties;
    private final UpdaterPaths paths;
    private final UpdateSource source;
    private final SignatureVerifier signatureVerifier;
    private final StagingService staging;
    private final List<UpdateValidator> validators;
    private final Installer installer;
    private final StateStore stateStore;
    private final RestartStrategy restartStrategy;
    private final List<UpdateListener> listeners;
    private final Supplier<String> buildVersion;
    private final ReentrantLock lock = new ReentrantLock();

    private volatile StagedUpdate lastStaged;

    public UpdateManager(SelfUpdaterProperties properties, UpdaterPaths paths, UpdateSource source,
                         SignatureVerifier signatureVerifier, List<UpdateValidator> validators, Installer installer,
                         StateStore stateStore, RestartStrategy restartStrategy, List<UpdateListener> listeners,
                         Supplier<String> buildVersion) {
        this.properties = properties;
        this.paths = paths;
        this.source = source;
        this.signatureVerifier = signatureVerifier;
        this.staging = new StagingService(paths, properties, source);
        this.validators = List.copyOf(validators);
        this.installer = installer;
        this.stateStore = stateStore;
        this.restartStrategy = restartStrategy;
        this.listeners = List.copyOf(listeners);
        this.buildVersion = buildVersion;
    }

    /** The version considered current: the highest of the configured/build version and the last installed one. */
    public String currentVersion() {
        String configured = properties.getCurrentVersion();
        if (configured == null || configured.isBlank()) configured = buildVersion.get();
        String installed = stateStore.load().installedVersion();
        String best = Versions.compare(installed, configured) > 0 ? installed : configured;
        return best == null || best.isBlank() ? "0" : best;
    }

    /** Fetches and verifies the manifest; returns it only if it is newer than the current version. */
    public Optional<UpdateManifest> check() {
        return withLock(this::checkInternal);
    }

    /** Downloads, verifies and stages the available update without touching production. */
    public UpdateResult prepare() {
        return withLock(() -> {
            String current = currentVersion();
            Optional<UpdateManifest> m = checkInternal();
            if (m.isEmpty()) return new UpdateResult(UpdateResult.Outcome.UP_TO_DATE, current, null, "Up to date");
            try {
                StagedUpdate staged = stageAndValidate(m.get(), current, false);
                return new UpdateResult(UpdateResult.Outcome.STAGED, staged.version(), null,
                        "Downloaded, verified and staged in " + staged.stagingDir());
            } catch (RuntimeException e) {
                return fail(m.get().version(), e);
            }
        });
    }

    /** Full pipeline: check, download, verify, stage, validate, install, restart. */
    public UpdateResult update() {
        return withLock(() -> {
            String current = currentVersion();
            Optional<UpdateManifest> m;
            try {
                m = checkInternal();
            } catch (RuntimeException e) {
                return fail(null, e);
            }
            if (m.isEmpty()) return new UpdateResult(UpdateResult.Outcome.UP_TO_DATE, current, null, "Up to date");
            UpdateManifest manifest = m.get();
            try {
                StagedUpdate staged = stageAndValidate(manifest, current, true);
                Journal journal = installer.install(staged);
                stateStore.save(stateStore.load().withInstalled(staged.version(), journal.id()));
                installer.prune(properties.getKeepBackups());
                lastStaged = null;
                listeners.forEach(l -> safely(() -> l.onInstalled(staged, journal.id())));
                restartStrategy.restart(staged.version());
                return new UpdateResult(UpdateResult.Outcome.INSTALLED, staged.version(), journal.id(),
                        "Installed " + staged.version() + " (was " + current + ")");
            } catch (RuntimeException e) {
                return fail(manifest.version(), e);
            }
        });
    }

    /** Restores the files replaced by the most recent install (or by {@code backupId} when given). */
    public UpdateResult rollback(String backupId) {
        return withLock(() -> {
            try {
                Optional<Journal> j = backupId == null || backupId.isBlank() ? installer.latestActive() : installer.find(backupId);
                if (j.isEmpty()) {
                    return new UpdateResult(UpdateResult.Outcome.FAILED, currentVersion(), null, "No backup to roll back to");
                }
                Journal journal = j.get();
                if (journal.status() == Journal.Status.ROLLED_BACK) {
                    return new UpdateResult(UpdateResult.Outcome.FAILED, currentVersion(), journal.id(), "Already rolled back");
                }
                installer.rollback(journal);
                stateStore.save(stateStore.load().rolledBackTo(journal.from()));
                listeners.forEach(l -> safely(() -> l.onRolledBack(journal.from(), journal.id())));
                restartStrategy.restart(journal.from());
                return new UpdateResult(UpdateResult.Outcome.ROLLED_BACK, journal.from(), journal.id(),
                        "Restored " + journal.from() + " from backup " + journal.id());
            } catch (IOException e) {
                throw new UpdateException("Rollback failed: " + e.getMessage(), e);
            }
        });
    }

    public Map<String, Object> status() {
        UpdateState s = stateStore.load();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("currentVersion", currentVersion());
        m.put("manifestUrl", properties.getManifestUrl());
        m.put("appDir", paths.appDir().toString());
        m.put("signatureRequired", properties.getSignature().isRequired());
        m.put("lastCheck", s.lastCheck());
        m.put("lastError", s.lastError());
        m.put("pendingVersion", s.pendingVersion());
        StagedUpdate st = lastStaged;
        m.put("stagedVersion", st == null ? null : st.version());
        try {
            m.put("backups", installer.list().stream().map(j -> j.id() + " [" + j.status() + "]").toList());
        } catch (IOException e) {
            m.put("backups", List.of());
        }
        m.put("inProgress", lock.isLocked());
        return m;
    }

    // ------------------------------------------------------------------

    private Optional<UpdateManifest> checkInternal() {
        if (properties.getManifestUrl() == null || properties.getManifestUrl().isBlank()) {
            throw new UpdateException("self-updater.manifest-url is not configured");
        }
        URI uri = URI.create(properties.getManifestUrl());
        stateStore.save(stateStore.load().withLastCheck(OffsetDateTime.now().toString()));
        byte[] bytes;
        try {
            bytes = source.fetch(uri);
        } catch (IOException e) {
            throw new UpdateException("Could not fetch manifest " + uri + ": " + e.getMessage(), e);
        }
        if (signatureVerifier != null) {
            URI sigUri = properties.getSignatureUrl() != null && !properties.getSignatureUrl().isBlank()
                    ? URI.create(properties.getSignatureUrl()) : URI.create(uri + ".sig");
            byte[] sig;
            try {
                sig = source.fetch(sigUri);
            } catch (IOException e) {
                throw new UpdateException("Could not fetch manifest signature " + sigUri + ": " + e.getMessage(), e);
            }
            signatureVerifier.verify(bytes, sig);
            log.debug("Manifest signature verified");
        } else if (properties.getSignature().isRequired()) {
            throw new UpdateException("Signature required but no public key configured");
        }
        UpdateManifest manifest = ManifestParser.parse(bytes);
        String current = currentVersion();
        if (!Versions.isNewer(manifest.version(), current)
                && !(properties.isAllowDowngrade() && !manifest.version().equals(current))) {
            log.debug("No update: manifest {} vs current {}", manifest.version(), current);
            return Optional.empty();
        }
        log.info("Update available: {} -> {}", current, manifest.version());
        listeners.forEach(l -> safely(() -> l.onUpdateAvailable(manifest, current)));
        return Optional.of(manifest);
    }

    private StagedUpdate stageAndValidate(UpdateManifest manifest, String current, boolean validate) {
        StagedUpdate staged = staging.stage(manifest, URI.create(properties.getManifestUrl()), current);
        lastStaged = staged;
        listeners.forEach(l -> safely(() -> l.onStaged(staged)));
        if (!validate) return staged;
        ValidationContext ctx = new ValidationContext(manifest, staged.stagingDir(), paths.appDir(), properties);
        for (UpdateValidator v : validators) {
            log.info("Validating staged update {} with {}", manifest.version(), v.name());
            try {
                v.validate(ctx);
            } catch (UpdateException e) {
                throw new UpdateException("Validation '" + v.name() + "' rejected " + manifest.version() + ": "
                        + e.getMessage(), e);
            } catch (Exception e) {
                throw new UpdateException("Validation '" + v.name() + "' failed for " + manifest.version() + ": " + e, e);
            }
        }
        listeners.forEach(l -> safely(() -> l.onValidated(staged)));
        return staged;
    }

    private UpdateResult fail(String version, RuntimeException e) {
        log.error("Update {} failed: {}", version == null ? "check" : version, e.getMessage());
        stateStore.save(stateStore.load().withError(OffsetDateTime.now() + " " + e.getMessage()));
        listeners.forEach(l -> safely(() -> l.onFailed(version, e)));
        return new UpdateResult(UpdateResult.Outcome.FAILED, version, null, e.getMessage());
    }

    private <T> T withLock(Supplier<T> action) {
        if (!lock.tryLock()) throw new UpdateException("Another update operation is already running");
        try {
            return action.get();
        } finally {
            lock.unlock();
        }
    }

    private static void safely(Runnable r) {
        try {
            r.run();
        } catch (RuntimeException e) {
            log.warn("Update listener failed: {}", e.toString());
        }
    }
}
