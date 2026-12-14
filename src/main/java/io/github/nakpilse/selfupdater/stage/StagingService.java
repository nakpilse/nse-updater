package io.github.nakpilse.selfupdater.stage;

import io.github.nakpilse.selfupdater.SelfUpdaterProperties;
import io.github.nakpilse.selfupdater.UpdateException;
import io.github.nakpilse.selfupdater.UpdaterPaths;
import io.github.nakpilse.selfupdater.internal.FileOps;
import io.github.nakpilse.selfupdater.manifest.ManifestFile;
import io.github.nakpilse.selfupdater.manifest.UpdateManifest;
import io.github.nakpilse.selfupdater.source.UpdateSource;
import io.github.nakpilse.selfupdater.verify.Hashing;
import io.github.nakpilse.selfupdater.verify.PathGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;

/**
 * Downloads every file of a manifest, verifies size and SHA-256, and builds an isolated staging copy of the application.
 * Production files are only ever read here, never written.
 */
public class StagingService {

    private static final Logger log = LoggerFactory.getLogger(StagingService.class);

    private final UpdaterPaths paths;
    private final SelfUpdaterProperties properties;
    private final UpdateSource source;

    public StagingService(UpdaterPaths paths, SelfUpdaterProperties properties, UpdateSource source) {
        this.paths = paths;
        this.properties = properties;
        this.source = source;
    }

    public StagedUpdate stage(UpdateManifest manifest, URI manifestUri, String fromVersion) {
        String safeVersion = manifest.version().replaceAll("[^A-Za-z0-9._-]", "_");
        Path download = paths.downloads().resolve(safeVersion);
        Path staging = paths.staging().resolve(safeVersion);
        try {
            FileOps.deleteRecursively(paths.downloads());
            FileOps.deleteRecursively(paths.staging());
            Files.createDirectories(download);
            Files.createDirectories(staging);

            // 1. download + verify into an isolated download area
            for (ManifestFile f : manifest.files()) {
                Path target = PathGuard.resolveInside(download, f.path());
                URI uri = manifestUri.resolve(f.url());
                log.info("Downloading {} from {}", f.path(), uri);
                try {
                    source.download(uri, target, f.size());
                } catch (IOException e) {
                    throw new UpdateException("Download of " + f.path() + " failed: " + e.getMessage(), e);
                }
                verify(f, target);
            }
            for (String r : manifest.remove()) {
                PathGuard.resolveInside(paths.appDir(), r);
            }

            // 2. build the complete candidate application
            if (properties.getStaging().isCopyCurrentFiles()) {
                copyCurrentApplication(staging);
            }
            for (ManifestFile f : manifest.files()) {
                Path from = PathGuard.resolveInside(download, f.path());
                Path to = PathGuard.resolveInside(staging, f.path());
                Files.createDirectories(to.getParent());
                Files.copy(from, to, StandardCopyOption.REPLACE_EXISTING);
            }
            for (String r : manifest.remove()) {
                Files.deleteIfExists(PathGuard.resolveInside(staging, r));
            }
            FileOps.deleteRecursively(download);
            log.info("Update {} staged in {}", manifest.version(), staging);
            return new StagedUpdate(manifest, fromVersion, staging);
        } catch (IOException e) {
            throw new UpdateException("Staging failed: " + e.getMessage(), e);
        }
    }

    /** Verifies size and SHA-256 of a downloaded file; deletes it and fails on mismatch. */
    public static void verify(ManifestFile f, Path file) throws IOException {
        long size = Files.size(file);
        if (f.size() >= 0 && size != f.size()) {
            Files.deleteIfExists(file);
            throw new UpdateException("Integrity check failed for " + f.path() + ": expected " + f.size()
                    + " bytes but got " + size);
        }
        String actual = Hashing.sha256Hex(file);
        if (!Hashing.matches(f.sha256(), actual)) {
            Files.deleteIfExists(file);
            throw new UpdateException("Integrity check failed for " + f.path() + ": SHA-256 mismatch (expected "
                    + f.sha256() + ", got " + actual + ")");
        }
    }

    private void copyCurrentApplication(Path staging) throws IOException {
        Path app = paths.appDir();
        Path work = paths.workDir();
        List<PathMatcher> excludes = properties.getStaging().getExclude().stream()
                .map(g -> FileSystems.getDefault().getPathMatcher("glob:" + g))
                .toList();
        Files.walkFileTree(app, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (dir.startsWith(work)) return FileVisitResult.SKIP_SUBTREE;
                Path rel = app.relativize(dir);
                if (!rel.toString().isEmpty() && excluded(rel, excludes)) return FileVisitResult.SKIP_SUBTREE;
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Path rel = app.relativize(file);
                if (excluded(rel, excludes) || file.getFileName().toString().endsWith(".selfupdate-tmp")) {
                    return FileVisitResult.CONTINUE;
                }
                Path to = staging.resolve(rel.toString());
                Files.createDirectories(to.getParent());
                Files.copy(file, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) {
                log.warn("Skipping unreadable file {} while staging: {}", file, exc.getMessage());
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static boolean excluded(Path rel, List<PathMatcher> excludes) {
        Path unix = Path.of(rel.toString().replace('\\', '/'));
        for (PathMatcher m : excludes) {
            if (m.matches(unix)) return true;
            // "logs/**" should also exclude the "logs" directory itself
            if (m.matches(unix.resolve("x"))) return true;
        }
        return false;
    }
}
