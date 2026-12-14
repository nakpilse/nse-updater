package io.github.nakpilse.selfupdater.install;

import io.github.nakpilse.selfupdater.UpdateException;
import io.github.nakpilse.selfupdater.UpdaterPaths;
import io.github.nakpilse.selfupdater.internal.FileOps;
import io.github.nakpilse.selfupdater.manifest.ManifestFile;
import io.github.nakpilse.selfupdater.stage.StagedUpdate;
import io.github.nakpilse.selfupdater.verify.Hashing;
import io.github.nakpilse.selfupdater.verify.PathGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Swaps a validated staged update into production: back up, replace atomically file by file, verify, and roll back
 * everything if any step fails.
 */
public class Installer {

    private static final Logger log = LoggerFactory.getLogger(Installer.class);
    private static final DateTimeFormatter ID = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");

    private final UpdaterPaths paths;

    public Installer(UpdaterPaths paths) {
        this.paths = paths;
    }

    /** @return the journal of the completed install (its id identifies the backup) */
    public Journal install(StagedUpdate staged) {
        Path app = paths.appDir();
        String id = LocalDateTime.now().format(ID) + "_" + safe(staged.fromVersion()) + "_to_" + safe(staged.version());
        Path backupDir = paths.backups().resolve(id);
        Journal journal;
        try {
            Files.createDirectories(backupDir);
            List<Journal.Entry> entries = new ArrayList<>();
            Path backupFiles = backupDir.resolve("files");
            // 1. back up everything we are about to change (copies; production is still untouched)
            for (ManifestFile f : staged.manifest().files()) {
                Path target = PathGuard.resolveInside(app, f.path());
                if (Files.exists(target)) {
                    copy(target, PathGuard.resolveInside(backupFiles, f.path()));
                    entries.add(new Journal.Entry(Journal.Action.REPLACED, f.path()));
                } else {
                    entries.add(new Journal.Entry(Journal.Action.ADDED, f.path()));
                }
            }
            for (String r : staged.manifest().remove()) {
                Path target = PathGuard.resolveInside(app, r);
                if (Files.exists(target)) {
                    copy(target, PathGuard.resolveInside(backupFiles, r));
                    entries.add(new Journal.Entry(Journal.Action.REMOVED, r));
                }
            }
            journal = new Journal(backupDir, Journal.Status.IN_PROGRESS, staged.fromVersion(), staged.version(), entries);
            journal.write();
        } catch (IOException | RuntimeException e) {
            throw new UpdateException("Backup failed, production was not modified: " + e.getMessage(), e);
        }

        try {
            // 2. swap files in, each one atomically
            for (ManifestFile f : staged.manifest().files()) {
                FileOps.replaceAtomically(PathGuard.resolveInside(staged.stagingDir(), f.path()),
                        PathGuard.resolveInside(app, f.path()));
            }
            for (String r : staged.manifest().remove()) {
                Files.deleteIfExists(PathGuard.resolveInside(app, r));
            }
            // 3. verify what is now in production
            for (ManifestFile f : staged.manifest().files()) {
                String actual = Hashing.sha256Hex(PathGuard.resolveInside(app, f.path()));
                if (!Hashing.matches(f.sha256(), actual)) {
                    throw new UpdateException("Post-install checksum mismatch for " + f.path());
                }
            }
            journal.setStatus(Journal.Status.COMPLETE);
            log.info("Installed update {} (backup {})", staged.version(), id);
            return journal;
        } catch (Exception e) {
            log.error("Install of {} failed, rolling back: {}", staged.version(), e.getMessage());
            try {
                rollback(journal);
            } catch (Exception rb) {
                e.addSuppressed(rb);
                throw new UpdateException("Install failed AND rollback failed; restore manually from " + backupDir, e);
            }
            throw new UpdateException("Install failed and was rolled back: " + e.getMessage(), e);
        }
    }

    /** Restores production to the state recorded before the given install. */
    public void rollback(Journal journal) throws IOException {
        Path app = paths.appDir();
        for (Journal.Entry e : journal.entries()) {
            Path target = PathGuard.resolveInside(app, e.path());
            switch (e.action()) {
                case REPLACED, REMOVED -> FileOps.replaceAtomically(
                        PathGuard.resolveInside(journal.backupFilesDir(), e.path()), target);
                case ADDED -> Files.deleteIfExists(target);
            }
        }
        journal.setStatus(Journal.Status.ROLLED_BACK);
        log.warn("Rolled back update {} -> restored {}", journal.to(), journal.from());
    }

    public Optional<Journal> find(String id) throws IOException {
        Path dir = paths.backups().resolve(id).normalize();
        if (!dir.startsWith(paths.backups()) || !Files.exists(dir.resolve(Journal.FILE))) return Optional.empty();
        return Optional.of(Journal.read(dir));
    }

    /** Most recent install that is still in effect (status COMPLETE or IN_PROGRESS). */
    public Optional<Journal> latestActive() throws IOException {
        for (Journal j : list()) {
            if (j.status() != Journal.Status.ROLLED_BACK) return Optional.of(j);
        }
        return Optional.empty();
    }

    /** All journals, newest first. */
    public List<Journal> list() throws IOException {
        if (!Files.isDirectory(paths.backups())) return List.of();
        List<Journal> out = new ArrayList<>();
        try (Stream<Path> s = Files.list(paths.backups())) {
            for (Path d : s.filter(p -> Files.exists(p.resolve(Journal.FILE)))
                    .sorted(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed()).toList()) {
                out.add(Journal.read(d));
            }
        }
        return out;
    }

    /** Deletes all but the newest {@code keep} backups. */
    public void prune(int keep) {
        try {
            List<Journal> all = list();
            for (int k = Math.max(keep, 1); k < all.size(); k++) {
                FileOps.deleteRecursively(all.get(k).backupDir());
            }
        } catch (IOException e) {
            log.warn("Could not prune old backups: {}", e.getMessage());
        }
    }

    private static void copy(Path from, Path to) throws IOException {
        Files.createDirectories(to.getParent());
        Files.copy(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
    }

    private static String safe(String v) {
        return v == null ? "unknown" : v.replaceAll("[^A-Za-z0-9.-]", "-");
    }
}
