package io.github.nakpilse.selfupdater.state;

import io.github.nakpilse.selfupdater.internal.FileOps;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Reads and atomically writes {@link UpdateState}. */
public class StateStore {

    private final Path file;

    public StateStore(Path file) {
        this.file = file;
    }

    public synchronized UpdateState load() {
        if (!Files.exists(file)) return UpdateState.empty();
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            p.load(in);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + file, e);
        }
        int failed;
        try {
            failed = Integer.parseInt(p.getProperty("failedStarts", "0"));
        } catch (NumberFormatException e) {
            failed = 0;
        }
        return new UpdateState(p.getProperty("installedVersion"), p.getProperty("pendingBackupId"),
                p.getProperty("pendingVersion"), failed, p.getProperty("lastError"), p.getProperty("lastCheck"));
    }

    public synchronized void save(UpdateState s) {
        Properties p = new Properties();
        put(p, "installedVersion", s.installedVersion());
        put(p, "pendingBackupId", s.pendingBackupId());
        put(p, "pendingVersion", s.pendingVersion());
        put(p, "failedStarts", String.valueOf(s.failedStarts()));
        put(p, "lastError", s.lastError());
        put(p, "lastCheck", s.lastCheck());
        StringWriter w = new StringWriter();
        try {
            p.store(w, "spring-boot-self-updater state - do not edit while the application is running");
            FileOps.writeAtomically(file, w.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write " + file, e);
        }
    }

    private static void put(Properties p, String k, String v) {
        if (v != null) p.setProperty(k, v);
    }
}
