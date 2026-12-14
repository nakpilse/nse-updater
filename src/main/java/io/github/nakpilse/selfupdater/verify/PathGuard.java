package io.github.nakpilse.selfupdater.verify;

import io.github.nakpilse.selfupdater.UpdateException;

import java.nio.file.Path;

/** Prevents a manifest from writing outside the application directory ("zip slip" / path traversal). */
public final class PathGuard {

    private PathGuard() {
    }

    /**
     * Resolves a manifest-relative path against {@code root} and fails if it escapes it.
     */
    public static Path resolveInside(Path root, String relative) {
        if (relative == null || relative.isBlank()) {
            throw new UpdateException("Manifest entry has an empty path");
        }
        String normalisedSeparators = relative.replace('\\', '/');
        if (normalisedSeparators.startsWith("/") || normalisedSeparators.matches("^[A-Za-z]:.*")) {
            throw new UpdateException("Manifest path must be relative: " + relative);
        }
        for (String part : normalisedSeparators.split("/")) {
            if (part.equals("..")) {
                throw new UpdateException("Manifest path must not contain '..': " + relative);
            }
        }
        Path base = root.toAbsolutePath().normalize();
        Path resolved = base.resolve(normalisedSeparators).normalize();
        if (!resolved.startsWith(base) || resolved.equals(base)) {
            throw new UpdateException("Manifest path escapes the target directory: " + relative);
        }
        return resolved;
    }
}
