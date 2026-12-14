package io.github.nakpilse.selfupdater.manifest;

import java.util.List;
import java.util.Map;

/**
 * Description of a release, served by the update source as JSON.
 *
 * <pre>{@code
 * {
 *   "version": "1.4.0",
 *   "releaseNotes": "Fixes invoice rounding",
 *   "files":  [ { "path": "app.jar", "url": "app-1.4.0.jar", "sha256": "ab12...", "size": 48213312 } ],
 *   "remove": [ "static/old.js" ],
 *   "metadata": { "minJava": "17" }
 * }
 * }</pre>
 */
public record UpdateManifest(String version, String releaseNotes, List<ManifestFile> files, List<String> remove,
                             Map<String, Object> metadata) {

    public UpdateManifest {
        files = files == null ? List.of() : List.copyOf(files);
        remove = remove == null ? List.of() : List.copyOf(remove);
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }
}
