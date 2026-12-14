package io.github.nakpilse.selfupdater;

import io.github.nakpilse.selfupdater.boot.BootGuard;
import io.github.nakpilse.selfupdater.install.Installer;
import io.github.nakpilse.selfupdater.install.Journal;
import io.github.nakpilse.selfupdater.manifest.ManifestFile;
import io.github.nakpilse.selfupdater.manifest.UpdateManifest;
import io.github.nakpilse.selfupdater.stage.StagedUpdate;
import io.github.nakpilse.selfupdater.state.StateStore;
import io.github.nakpilse.selfupdater.state.UpdateState;
import io.github.nakpilse.selfupdater.verify.Hashing;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.mock.env.MockEnvironment;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static io.github.nakpilse.selfupdater.TestSupport.write;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InstallerAndBootGuardTest {

    @TempDir
    Path tmp;

    @Test
    void failureHalfwayThroughSwapRestoresEverything() throws Exception {
        Path app = tmp.resolve("app");
        Path staging = tmp.resolve("staging");
        write(app.resolve("a.txt"), "old a");
        write(app.resolve("b.txt"), "old b");
        write(staging.resolve("a.txt"), "new a");
        // b.txt is missing from staging -> the second copy fails after a.txt was already swapped
        UpdateManifest m = new UpdateManifest("2", null, List.of(
                new ManifestFile("a.txt", "a.txt", Hashing.sha256Hex("new a".getBytes()), -1),
                new ManifestFile("b.txt", "b.txt", Hashing.sha256Hex("new b".getBytes()), -1)), List.of(), Map.of());
        Installer installer = new Installer(new UpdaterPaths(app, app.resolve(".self-updater")));

        assertThatThrownBy(() -> installer.install(new StagedUpdate(m, "1", staging)))
                .isInstanceOf(UpdateException.class)
                .hasMessageContaining("rolled back");

        assertThat(app.resolve("a.txt")).hasContent("old a");
        assertThat(app.resolve("b.txt")).hasContent("old b");
        assertThat(installer.list()).singleElement().extracting(Journal::status).isEqualTo(Journal.Status.ROLLED_BACK);
    }

    @Test
    void bootGuardRollsBackVersionThatKeepsFailingToStart() throws Exception {
        Path app = tmp.resolve("app");
        Path staging = tmp.resolve("staging");
        write(app.resolve("app.jar"), "old");
        write(staging.resolve("app.jar"), "new");
        UpdaterPaths paths = new UpdaterPaths(app, app.resolve(".self-updater"));
        Installer installer = new Installer(paths);
        UpdateManifest m = new UpdateManifest("2.0", null, List.of(
                new ManifestFile("app.jar", "app.jar", Hashing.sha256Hex("new".getBytes()), -1)), List.of(), Map.of());
        Journal j = installer.install(new StagedUpdate(m, "1.0", staging));
        StateStore store = new StateStore(paths.stateFile());
        store.save(UpdateState.empty().withInstalled("2.0", j.id()));
        assertThat(app.resolve("app.jar")).hasContent("new");

        MockEnvironment env = new MockEnvironment()
                .withProperty("self-updater.app-dir", app.toString())
                .withProperty("self-updater.restart.max-failed-starts", "2");

        start(env);   // start 1 of new version (crashes later)
        start(env);   // start 2 (crashes later)
        assertThat(store.load().failedStarts()).isEqualTo(2);
        assertThat(app.resolve("app.jar")).hasContent("new");

        assertThatThrownBy(() -> start(env)).isInstanceOf(BootGuard.BootGuardRollbackException.class);
        assertThat(app.resolve("app.jar")).hasContent("old");
        assertThat(store.load().installedVersion()).isEqualTo("1.0");
        assertThat(store.load().pendingVersion()).isNull();
    }

    @Test
    void bootGuardRestoresInterruptedInstall() throws Exception {
        Path app = tmp.resolve("app");
        write(app.resolve("app.jar"), "half-written new");
        Path backup = app.resolve(".self-updater/backups/20260101-000000-000_1_to_2");
        write(backup.resolve("files/app.jar"), "old");
        new Journal(backup, Journal.Status.IN_PROGRESS, "1", "2",
                List.of(new Journal.Entry(Journal.Action.REPLACED, "app.jar"))).write();

        start(new MockEnvironment().withProperty("self-updater.app-dir", app.toString()));

        assertThat(app.resolve("app.jar")).hasContent("old");
        assertThat(Files.readString(backup.resolve("journal.txt"))).contains("ROLLED_BACK");
    }

    private static void start(MockEnvironment env) {
        new BootGuard().onApplicationEvent(new ApplicationEnvironmentPreparedEvent(
                null, new SpringApplication(), new String[0], env));
    }
}
