package io.github.nakpilse.selfupdater.restart;

/**
 * Called after an update was installed. The default implementation follows {@code self-updater.restart.mode}.
 * Provide your own bean to e.g. trigger a Kubernetes rollout or call a process manager.
 */
@FunctionalInterface
public interface RestartStrategy {

    void restart(String installedVersion);
}
