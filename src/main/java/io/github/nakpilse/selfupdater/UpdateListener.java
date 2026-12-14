package io.github.nakpilse.selfupdater;

import io.github.nakpilse.selfupdater.manifest.UpdateManifest;
import io.github.nakpilse.selfupdater.stage.StagedUpdate;

/** Callbacks for update lifecycle events. Declare beans implementing this to send notifications, metrics, etc. */
public interface UpdateListener {

    default void onUpdateAvailable(UpdateManifest manifest, String currentVersion) { }

    default void onStaged(StagedUpdate staged) { }

    default void onValidated(StagedUpdate staged) { }

    default void onInstalled(StagedUpdate staged, String backupId) { }

    default void onFailed(String version, Exception error) { }

    default void onRolledBack(String restoredVersion, String backupId) { }
}
