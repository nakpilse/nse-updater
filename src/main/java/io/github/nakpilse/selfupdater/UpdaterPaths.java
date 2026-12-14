package io.github.nakpilse.selfupdater;

import java.nio.file.Path;

/** Resolved directories used by the updater. */
public record UpdaterPaths(Path appDir, Path workDir) {

    public static UpdaterPaths from(SelfUpdaterProperties p) {
        Path app = Path.of(p.getAppDir() == null ? "." : p.getAppDir()).toAbsolutePath().normalize();
        Path work = app.resolve(p.getWorkDir() == null ? ".self-updater" : p.getWorkDir()).toAbsolutePath().normalize();
        return new UpdaterPaths(app, work);
    }

    public Path downloads() { return workDir.resolve("downloads"); }
    public Path staging() { return workDir.resolve("staging"); }
    public Path backups() { return workDir.resolve("backups"); }
    public Path stateFile() { return workDir.resolve("state.properties"); }
}
