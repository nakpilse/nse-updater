package io.github.nakpilse.selfupdater.restart;

import io.github.nakpilse.selfupdater.SelfUpdaterProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContext;

/** NONE: log that a restart is required. EXIT: gracefully close the context and exit so a supervisor restarts the app. */
public class DefaultRestartStrategy implements RestartStrategy {

    private static final Logger log = LoggerFactory.getLogger(DefaultRestartStrategy.class);

    private final SelfUpdaterProperties.Restart config;
    private final ApplicationContext context;

    public DefaultRestartStrategy(SelfUpdaterProperties.Restart config, ApplicationContext context) {
        this.config = config;
        this.context = context;
    }

    @Override
    public void restart(String installedVersion) {
        if (config.getMode() != SelfUpdaterProperties.RestartMode.EXIT) {
            log.warn("Version {} installed. Restart the application to run it.", installedVersion);
            return;
        }
        Thread t = new Thread(() -> {
            try {
                Thread.sleep(config.getDelay().toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            log.warn("Exiting with code {} so the supervisor can start version {}", config.getExitCode(), installedVersion);
            int code = SpringApplication.exit(context, () -> config.getExitCode());
            System.exit(code);
        }, "self-updater-restart");
        t.setDaemon(false);
        t.start();
    }
}
