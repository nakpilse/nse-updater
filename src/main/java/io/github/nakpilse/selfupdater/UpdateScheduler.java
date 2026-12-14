package io.github.nakpilse.selfupdater;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Periodic update checks on a single daemon thread, started once the application is ready. */
public class UpdateScheduler implements ApplicationListener<ApplicationReadyEvent>, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(UpdateScheduler.class);

    private final UpdateManager manager;
    private final SelfUpdaterProperties.Schedule config;
    private ScheduledExecutorService executor;

    public UpdateScheduler(UpdateManager manager, SelfUpdaterProperties.Schedule config) {
        this.manager = manager;
        this.config = config;
    }

    @Override
    public synchronized void onApplicationEvent(ApplicationReadyEvent event) {
        if (executor != null) return;
        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "self-updater");
            t.setDaemon(true);
            return t;
        });
        executor.scheduleWithFixedDelay(this::run, config.getInitialDelay().toMillis(),
                config.getInterval().toMillis(), TimeUnit.MILLISECONDS);
        log.info("Self-updater checks every {} (auto-apply: {})", config.getInterval(), config.isAutoApply());
    }

    void run() {
        try {
            UpdateResult r = config.isAutoApply() ? manager.update() : manager.prepare();
            if (r.outcome() != UpdateResult.Outcome.UP_TO_DATE) log.info("Scheduled update check: {}", r);
        } catch (RuntimeException e) {
            log.warn("Scheduled update check failed: {}", e.getMessage());
        }
    }

    @Override
    public synchronized void destroy() {
        if (executor != null) executor.shutdownNow();
    }
}
