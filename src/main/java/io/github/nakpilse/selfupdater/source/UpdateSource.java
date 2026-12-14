package io.github.nakpilse.selfupdater.source;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;

/**
 * Where updates come from. The default implementation handles http(s):// and file: URLs.
 * Provide your own bean (S3, Nexus, GitHub Releases, ...) to replace it.
 */
public interface UpdateSource {

    /** Fetches a small resource (manifest or signature) fully into memory. */
    byte[] fetch(URI uri) throws IOException;

    /**
     * Streams a file to {@code target}.
     *
     * @param maxBytes abort if more than this many bytes arrive; -1 for no limit
     */
    void download(URI uri, Path target, long maxBytes) throws IOException;
}
