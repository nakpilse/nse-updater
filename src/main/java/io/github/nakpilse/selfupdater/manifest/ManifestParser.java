package io.github.nakpilse.selfupdater.manifest;

import io.github.nakpilse.selfupdater.UpdateException;
import io.github.nakpilse.selfupdater.internal.MiniJson;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Parses and serialises {@link UpdateManifest} JSON. */
public final class ManifestParser {

    private static final Pattern SHA256 = Pattern.compile("^[0-9a-fA-F]{64}$");

    private ManifestParser() {
    }

    @SuppressWarnings("unchecked")
    public static UpdateManifest parse(byte[] json) {
        Object root;
        try {
            root = MiniJson.parse(new String(json, StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            throw new UpdateException("Update manifest is not valid JSON: " + e.getMessage(), e);
        }
        if (!(root instanceof Map<?, ?> m)) {
            throw new UpdateException("Update manifest must be a JSON object");
        }
        String version = str(m.get("version"));
        if (version == null || version.isBlank()) {
            throw new UpdateException("Update manifest has no 'version'");
        }
        List<ManifestFile> files = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Object rawFiles = m.get("files");
        if (rawFiles != null && !(rawFiles instanceof List)) {
            throw new UpdateException("'files' must be an array");
        }
        for (Object o : rawFiles == null ? List.of() : (List<Object>) rawFiles) {
            if (!(o instanceof Map<?, ?> f)) throw new UpdateException("Each entry in 'files' must be an object");
            String path = str(f.get("path"));
            String url = str(f.get("url"));
            String sha = str(f.get("sha256"));
            if (path == null || path.isBlank()) throw new UpdateException("A file entry has no 'path'");
            if (url == null || url.isBlank()) url = path;
            if (sha == null || !SHA256.matcher(sha).matches()) {
                throw new UpdateException("File '" + path + "' needs a 64-character hex 'sha256'");
            }
            if (!seen.add(path)) throw new UpdateException("Duplicate file path in manifest: " + path);
            long size = f.get("size") instanceof Number n ? n.longValue() : -1;
            files.add(new ManifestFile(path, url, sha.toLowerCase(), size));
        }
        List<String> remove = new ArrayList<>();
        if (m.get("remove") instanceof List<?> r) {
            for (Object o : r) remove.add(String.valueOf(o));
        }
        if (files.isEmpty() && remove.isEmpty()) {
            throw new UpdateException("Update manifest lists no files");
        }
        Map<String, Object> metadata = m.get("metadata") instanceof Map<?, ?> md ? (Map<String, Object>) md : Map.of();
        return new UpdateManifest(version, str(m.get("releaseNotes")), files, remove, metadata);
    }

    public static String toJson(UpdateManifest manifest) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("version", manifest.version());
        if (manifest.releaseNotes() != null) root.put("releaseNotes", manifest.releaseNotes());
        List<Object> files = new ArrayList<>();
        for (ManifestFile f : manifest.files()) {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("path", f.path());
            e.put("url", f.url());
            e.put("sha256", f.sha256());
            if (f.size() >= 0) e.put("size", f.size());
            files.add(e);
        }
        root.put("files", files);
        if (!manifest.remove().isEmpty()) root.put("remove", new ArrayList<>(manifest.remove()));
        if (!manifest.metadata().isEmpty()) root.put("metadata", new LinkedHashMap<>(manifest.metadata()));
        return MiniJson.write(root);
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }
}
