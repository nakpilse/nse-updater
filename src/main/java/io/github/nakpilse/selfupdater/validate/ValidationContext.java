package io.github.nakpilse.selfupdater.validate;

import io.github.nakpilse.selfupdater.SelfUpdaterProperties;
import io.github.nakpilse.selfupdater.manifest.UpdateManifest;

import java.nio.file.Path;

/**
 * What a validator can inspect.
 *
 * @param manifest   the verified manifest
 * @param stagingDir complete staged copy of the application (safe to read, run and modify)
 * @param appDir     the production directory (treat as read-only)
 */
public record ValidationContext(UpdateManifest manifest, Path stagingDir, Path appDir, SelfUpdaterProperties properties) {
}
