package io.github.nakpilse.selfupdater.stage;

import io.github.nakpilse.selfupdater.manifest.UpdateManifest;

import java.nio.file.Path;

/**
 * An update whose files are downloaded, integrity-checked and assembled into an isolated staging directory.
 *
 * @param manifest    the (verified) manifest
 * @param fromVersion version running when the update was staged
 * @param stagingDir  complete candidate copy of the application: current files plus the new ones
 */
public record StagedUpdate(UpdateManifest manifest, String fromVersion, Path stagingDir) {

    public String version() {
        return manifest.version();
    }
}
