package io.github.nakpilse.selfupdater;

import io.github.nakpilse.selfupdater.actuate.SelfUpdaterEndpoint;
import io.github.nakpilse.selfupdater.install.Installer;
import io.github.nakpilse.selfupdater.restart.DefaultRestartStrategy;
import io.github.nakpilse.selfupdater.restart.RestartStrategy;
import io.github.nakpilse.selfupdater.source.DefaultUpdateSource;
import io.github.nakpilse.selfupdater.source.UpdateSource;
import io.github.nakpilse.selfupdater.state.StateStore;
import io.github.nakpilse.selfupdater.validate.ArchiveValidator;
import io.github.nakpilse.selfupdater.validate.StagedChecksumValidator;
import io.github.nakpilse.selfupdater.validate.StagedLaunchValidator;
import io.github.nakpilse.selfupdater.validate.UpdateValidator;
import io.github.nakpilse.selfupdater.verify.SignatureVerifier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.info.BuildProperties;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Auto-configures the self-updater. Disable with {@code self-updater.enabled=false}. */
@AutoConfiguration
@ConditionalOnProperty(prefix = "self-updater", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(SelfUpdaterProperties.class)
public class SelfUpdaterAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public UpdaterPaths selfUpdaterPaths(SelfUpdaterProperties properties) {
        return UpdaterPaths.from(properties);
    }

    @Bean
    @ConditionalOnMissingBean
    public UpdateSource selfUpdaterSource(SelfUpdaterProperties properties) {
        return new DefaultUpdateSource(properties.getHeaders(), properties.getHttpTimeout());
    }

    @Bean
    @ConditionalOnMissingBean
    public RestartStrategy selfUpdaterRestartStrategy(SelfUpdaterProperties properties, ApplicationContext context) {
        return new DefaultRestartStrategy(properties.getRestart(), context);
    }

    @Bean
    @ConditionalOnMissingBean
    public UpdateManager selfUpdateManager(SelfUpdaterProperties properties, UpdaterPaths paths, UpdateSource source,
                                           RestartStrategy restartStrategy, ResourceLoader resourceLoader,
                                           ObjectProvider<UpdateValidator> customValidators,
                                           ObjectProvider<UpdateListener> listeners,
                                           ObjectProvider<BuildProperties> buildProperties) {
        List<UpdateValidator> validators = new ArrayList<>();
        validators.add(new StagedChecksumValidator());
        if (properties.getValidation().isCheckArchives()) validators.add(new ArchiveValidator());
        if (properties.getValidation().getLaunch().isEnabled()) validators.add(new StagedLaunchValidator());
        customValidators.orderedStream().forEach(validators::add);

        return new UpdateManager(properties, paths, source, signatureVerifier(properties, resourceLoader), validators,
                new Installer(paths), new StateStore(paths.stateFile()), restartStrategy,
                listeners.orderedStream().toList(),
                () -> {
                    BuildProperties bp = buildProperties.getIfAvailable();
                    return bp == null ? null : bp.getVersion();
                });
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "self-updater.schedule", name = "enabled", havingValue = "true")
    public UpdateScheduler selfUpdateScheduler(UpdateManager manager, SelfUpdaterProperties properties) {
        return new UpdateScheduler(manager, properties.getSchedule());
    }

    static SignatureVerifier signatureVerifier(SelfUpdaterProperties properties, ResourceLoader loader) {
        SelfUpdaterProperties.Signature cfg = properties.getSignature();
        String pem = cfg.getPublicKey();
        if ((pem == null || pem.isBlank()) && cfg.getPublicKeyLocation() != null && !cfg.getPublicKeyLocation().isBlank()) {
            Resource r = loader.getResource(cfg.getPublicKeyLocation());
            try (InputStream in = r.getInputStream()) {
                pem = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException("Cannot read self-updater public key " + cfg.getPublicKeyLocation(), e);
            }
        }
        if (pem == null || pem.isBlank()) {
            if (cfg.isRequired()) {
                throw new IllegalStateException("self-updater.signature.required=true but no public key is configured");
            }
            return null;
        }
        return new SignatureVerifier(pem, cfg.getAlgorithm());
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springframework.boot.actuate.endpoint.annotation.Endpoint")
    static class EndpointConfiguration {

        @Bean
        @ConditionalOnMissingBean
        SelfUpdaterEndpoint selfUpdaterEndpoint(UpdateManager manager) {
            return new SelfUpdaterEndpoint(manager);
        }
    }
}
