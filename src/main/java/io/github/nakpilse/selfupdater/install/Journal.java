package io.github.nakpilse.selfupdater.install;

import io.github.nakpilse.selfupdater.internal.FileOps;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Record of an install, kept in its backup directory. Written before production is modified so an interrupted
 * install (crash, power loss) can be rolled back on the next start.
 *
 * <pre>
 * status=IN_PROGRESS|COMPLETE|ROLLED_BACK
 * from=1.2.0
 * to=1.3.0
 * REPLACED app.jar
 * ADDED static/new.js
 * REMOVED static/old.js
 * </pre>
 */
public final class Journal {

    public enum Status { IN_PROGRESS, COMPLETE, ROLLED_BACK }

    public enum Action { REPLACED, ADDED, REMOVED }

    public record Entry(Action action, String path) {
    }

    public static final String FILE = "journal.txt";

    private final Path backupDir;
    private Status status;
    private final String from;
    private final String to;
    private final List<Entry> entries;

    public Journal(Path backupDir, Status status, String from, String to, List<Entry> entries) {
        this.backupDir = backupDir;
        this.status = status;
        this.from = from;
        this.to = to;
        this.entries = new ArrayList<>(entries);
    }

    public static Journal read(Path backupDir) throws IOException {
        Status status = Status.IN_PROGRESS;
        String from = null;
        String to = null;
        List<Entry> entries = new ArrayList<>();
        for (String line : Files.readAllLines(backupDir.resolve(FILE), StandardCharsets.UTF_8)) {
            if (line.startsWith("status=")) status = Status.valueOf(line.substring(7).trim());
            else if (line.startsWith("from=")) from = line.substring(5);
            else if (line.startsWith("to=")) to = line.substring(3);
            else if (!line.isBlank()) {
                int sp = line.indexOf(' ');
                entries.add(new Entry(Action.valueOf(line.substring(0, sp)), line.substring(sp + 1)));
            }
        }
        return new Journal(backupDir, status, from, to, entries);
    }

    public void write() throws IOException {
        StringBuilder b = new StringBuilder();
        b.append("status=").append(status).append('\n');
        b.append("from=").append(from == null ? "" : from).append('\n');
        b.append("to=").append(to).append('\n');
        for (Entry e : entries) b.append(e.action()).append(' ').append(e.path()).append('\n');
        FileOps.writeAtomically(backupDir.resolve(FILE), b.toString().getBytes(StandardCharsets.UTF_8));
    }

    public void setStatus(Status status) throws IOException {
        this.status = status;
        write();
    }

    public Path backupDir() { return backupDir; }
    public Path backupFilesDir() { return backupDir.resolve("files"); }
    public String id() { return backupDir.getFileName().toString(); }
    public Status status() { return status; }
    public String from() { return from == null || from.isEmpty() ? null : from; }
    public String to() { return to; }
    public List<Entry> entries() { return List.copyOf(entries); }
}
