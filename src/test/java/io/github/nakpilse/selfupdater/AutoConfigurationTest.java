package io.github.nakpilse.selfupdater;

import io.github.nakpilse.selfupdater.actuate.SelfUpdaterEndpoint;
import io.github.nakpilse.selfupdater.internal.Versions;
import io.github.nakpilse.selfupdater.manifest.ManifestParser;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(SelfUpdaterAutoConfiguration.class));

    @Test
    void createsBeansByDefault() {
        runner.withPropertyValues("self-updater.manifest-url=https://example.invalid/manifest.json")
                .run(ctx -> {
                    assertThat(ctx).hasSingleBean(UpdateManager.class);
                    assertThat(ctx).hasSingleBean(SelfUpdaterEndpoint.class);
                    assertThat(ctx).doesNotHaveBean(UpdateScheduler.class);
                });
    }

    @Test
    void schedulerOnlyWhenEnabled() {
        runner.withPropertyValues("self-updater.schedule.enabled=true")
                .run(ctx -> assertThat(ctx).hasSingleBean(UpdateScheduler.class));
    }

    @Test
    void backsOffWhenDisabled() {
        runner.withPropertyValues("self-updater.enabled=false")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(UpdateManager.class));
    }

    @Test
    void failsFastWhenSignatureRequiredWithoutKey() {
        runner.withPropertyValues("self-updater.signature.required=true")
                .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void versionsCompareSemantically() {
        assertThat(Versions.isNewer("1.10.0", "1.9.9")).isTrue();
        assertThat(Versions.isNewer("v2.0.0", "1.99")).isTrue();
        assertThat(Versions.isNewer("1.0.0", "1.0.0-RC1")).isTrue();
        assertThat(Versions.isNewer("1.0.0-RC1", "1.0.0")).isFalse();
        assertThat(Versions.isNewer("1.0", "1.0.0")).isFalse();
    }

    @Test
    void manifestParserRejectsBadInput() {
        assertThatThrownBy(() -> ManifestParser.parse("{\"version\":\"1\",\"files\":[{\"path\":\"a\",\"sha256\":\"xyz\"}]}".getBytes()))
                .hasMessageContaining("sha256");
        assertThatThrownBy(() -> ManifestParser.parse("not json".getBytes())).hasMessageContaining("JSON");
        assertThatThrownBy(() -> ManifestParser.parse("{\"files\":[]}".getBytes())).hasMessageContaining("version");
    }
}
