package io.github.nakpilse.selfupdater.source;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

/** Downloads over HTTP(S) with {@link HttpClient}, or reads {@code file:} URLs directly. */
public class DefaultUpdateSource implements UpdateSource {

    /** Manifests and signatures larger than this are rejected. */
    private static final long MAX_SMALL_RESOURCE = 10L * 1024 * 1024;

    private final HttpClient client;
    private final Map<String, String> headers;
    private final Duration timeout;

    public DefaultUpdateSource(Map<String, String> headers, Duration timeout) {
        this.headers = headers == null ? Map.of() : Map.copyOf(headers);
        this.timeout = timeout == null ? Duration.ofSeconds(60) : timeout;
        // NORMAL never follows an https -> http redirect
        this.client = HttpClient.newBuilder()
                .connectTimeout(this.timeout)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    @Override
    public byte[] fetch(URI uri) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = open(uri)) {
            copyLimited(in, out, MAX_SMALL_RESOURCE, uri);
        }
        return out.toByteArray();
    }

    @Override
    public void download(URI uri, Path target, long maxBytes) throws IOException {
        Files.createDirectories(target.getParent());
        try (InputStream in = open(uri); OutputStream out = Files.newOutputStream(target)) {
            copyLimited(in, out, maxBytes, uri);
        }
    }

    protected InputStream open(URI uri) throws IOException {
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
        if (scheme.equals("file")) {
            return Files.newInputStream(Path.of(uri));
        }
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new IOException("Unsupported URL scheme: " + uri);
        }
        HttpRequest.Builder rb = HttpRequest.newBuilder(uri).timeout(timeout).GET();
        headers.forEach(rb::header);
        try {
            HttpResponse<InputStream> r = client.send(rb.build(), HttpResponse.BodyHandlers.ofInputStream());
            if (r.statusCode() != 200) {
                r.body().close();
                throw new IOException("HTTP " + r.statusCode() + " from " + uri);
            }
            return r.body();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while downloading " + uri, e);
        }
    }

    private static void copyLimited(InputStream in, OutputStream out, long max, URI uri) throws IOException {
        byte[] buf = new byte[64 * 1024];
        long total = 0;
        int n;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (max >= 0 && total > max) {
                throw new IOException("Download from " + uri + " is larger than the expected " + max + " bytes");
            }
            out.write(buf, 0, n);
        }
    }
}
