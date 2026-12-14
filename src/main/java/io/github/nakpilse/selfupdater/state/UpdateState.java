package io.github.nakpilse.selfupdater.state;

/**
 * Persistent updater state, stored in {@code <work-dir>/state.properties}.
 *
 * @param installedVersion    version written by the last successful install
 * @param pendingBackupId     backup of the last install while the new version has not yet started successfully
 * @param pendingVersion      version waiting for confirmation
 * @param failedStarts        starts of the pending version that did not reach "ready"
 * @param lastError           last failure message
 * @param lastCheck           ISO timestamp of the last check
 */
public record UpdateState(String installedVersion, String pendingBackupId, String pendingVersion, int failedStarts,
                          String lastError, String lastCheck) {

    public static UpdateState empty() {
        return new UpdateState(null, null, null, 0, null, null);
    }

    public UpdateState withInstalled(String version, String backupId) {
        return new UpdateState(version, backupId, version, 0, null, lastCheck);
    }

    public UpdateState confirmed() {
        return new UpdateState(installedVersion, null, null, 0, lastError, lastCheck);
    }

    public UpdateState withFailedStarts(int n) {
        return new UpdateState(installedVersion, pendingBackupId, pendingVersion, n, lastError, lastCheck);
    }

    public UpdateState withError(String error) {
        return new UpdateState(installedVersion, pendingBackupId, pendingVersion, failedStarts, error, lastCheck);
    }

    public UpdateState withLastCheck(String ts) {
        return new UpdateState(installedVersion, pendingBackupId, pendingVersion, failedStarts, lastError, ts);
    }

    public UpdateState rolledBackTo(String version) {
        return new UpdateState(version, null, null, 0, lastError, lastCheck);
    }
}
