package io.github.nakpilse.selfupdater;

/**
 * Outcome of {@link UpdateManager#update()} and friends.
 *
 * @param outcome   what happened
 * @param version   the update's version, or the current version when nothing was available
 * @param backupId  backup created by the install (for rollback), when installed
 * @param message   human readable detail
 */
public record UpdateResult(Outcome outcome, String version, String backupId, String message) {

    public enum Outcome { UP_TO_DATE, AVAILABLE, STAGED, INSTALLED, FAILED, ROLLED_BACK }

    public boolean isInstalled() {
        return outcome == Outcome.INSTALLED;
    }
}
