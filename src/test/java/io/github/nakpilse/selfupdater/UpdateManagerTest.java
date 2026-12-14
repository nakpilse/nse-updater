package io.github.nakpilse.selfupdater;

import io.github.nakpilse.selfupdater.tool.ManifestTool;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static io.github.nakpilse.selfupdater.TestSupport.jar;
import static io.github.nakpilse.selfupdater.TestSupport.jarContent;
import static io.github.nakpilse.selfupdater.TestSupport.write;
import static org.assertj.core.api.Assertions.assertThat;

class UpdateManagerTest {

    @TempDir
    Path tmp;

    Path app;
    Path release;
    Path keys;
    SelfUpdaterProperties props;
    List<String> restarts = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        app = tmp.resolve("app");
        release = tmp.resolve("release");
        keys = tmp.resolve("keys");
        jar(app.resolve("app.jar"), "v1");
        write(app.resolve("config/application.yml"), "greeting: old");
        write(app.resolve("static/old.js"), "old()");
        write(app.resolve("logs/app.log"), "log line");

        jar(release.resolve("app.jar"), "v2");
        write(release.resolve("config/application.yml"), "greeting: new");
        write(release.resolve("static/new.js"), "fresh()");

        run("keygen", "--out", keys.toString());

        props = new SelfUpdaterProperties();
        props.setAppDir(app.toString());
        props.setCurrentVersion("1.0.0");
        props.setManifestUrl(release.resolve("manifest.json").toUri().toString());
        props.getSignature().setRequired(true);
    }

    private static void run(String... args) throws Exception {
        Method main = ManifestTool.class.getMethod("main", String[].class);
        main.invoke(null, (Object) args);
    }

    private void publish(String version, String... extra) throws Exception {
        List<String> a = new ArrayList<>(List.of("manifest", "--dir", release.toString(), "--version", version,
                "--key", keys.resolve("update-private.pem").toString()));
        a.addAll(List.of(extra));
        run(a.toArray(String[]::new));
    }

    private UpdateManager manager(UpdateValidatorStub... extra) throws Exception {
        return TestSupport.manager(props, Files.readString(keys.resolve("update-public.pem")), List.of(extra), restarts);
    }

    interface UpdateValidatorStub extends io.github.nakpilse.selfupdater.validate.UpdateValidator {
    }

    @Test
    void installsVerifiedUpdateAndCanRollBack() throws Exception {
        publish("1.1.0", "--remove", "static/old.js");
        UpdateManager m = manager();

        UpdateResult r = m.update();

        assertThat(r.outcome()).as(r.message()).isEqualTo(UpdateResult.Outcome.INSTALLED);
        assertThat(jarContent(app.resolve("app.jar"))).isEqualTo("v2");
        assertThat(app.resolve("config/application.yml")).hasContent("greeting: new");
        assertThat(app.resolve("static/new.js")).hasContent("fresh()");
        assertThat(app.resolve("static/old.js")).doesNotExist();
        assertThat(m.currentVersion()).isEqualTo("1.1.0");
        assertThat(restarts).containsExactly("1.1.0");
        // staging never copied logs
        assertThat(m.update().outcome()).isEqualTo(UpdateResult.Outcome.UP_TO_DATE);

        UpdateResult rb = m.rollback(null);

        assertThat(rb.outcome()).as(rb.message()).isEqualTo(UpdateResult.Outcome.ROLLED_BACK);
        assertThat(jarContent(app.resolve("app.jar"))).isEqualTo("v1");
        assertThat(app.resolve("config/application.yml")).hasContent("greeting: old");
        assertThat(app.resolve("static/old.js")).hasContent("old()");
        assertThat(app.resolve("static/new.js")).doesNotExist();
        assertThat(m.currentVersion()).isEqualTo("1.0.0");
    }

    @Test
    void rejectsFileWhoseChecksumDoesNotMatch() throws Exception {
        publish("1.1.0");
        write(release.resolve("config/application.yml"), "greeting: bad");

        UpdateResult r = manager().update();

        assertThat(r.outcome()).isEqualTo(UpdateResult.Outcome.FAILED);
        assertThat(r.message()).contains("Integrity check failed for config/application.yml");
        assertProductionUntouched();
    }

    @Test
    void rejectsManifestSignedWithAnotherKey() throws Exception {
        publish("1.1.0");
        run("keygen", "--out", tmp.resolve("other").toString());
        String otherPublic = Files.readString(tmp.resolve("other/update-public.pem"));

        UpdateResult r = TestSupport.manager(props, otherPublic, List.of(), restarts).update();

        assertThat(r.outcome()).isEqualTo(UpdateResult.Outcome.FAILED);
        assertThat(r.message()).contains("signature does not match");
        assertProductionUntouched();
    }

    @Test
    void rejectsEditedManifest() throws Exception {
        publish("1.1.0");
        Path manifest = release.resolve("manifest.json");
        Files.writeString(manifest, Files.readString(manifest).replace("1.1.0", "1.1.1"));

        UpdateResult r = manager().update();

        assertThat(r.outcome()).isEqualTo(UpdateResult.Outcome.FAILED);
        assertProductionUntouched();
    }

    @Test
    void rejectsUnsignedManifestWhenSignatureRequired() throws Exception {
        publish("1.1.0");
        Files.delete(release.resolve("manifest.json.sig"));

        UpdateResult r = manager().update();

        assertThat(r.outcome()).isEqualTo(UpdateResult.Outcome.FAILED);
        assertThat(r.message()).contains("signature");
        assertProductionUntouched();
    }

    @Test
    void customValidatorCanVetoBeforeProductionIsTouched() throws Exception {
        publish("1.1.0");
        UpdateResult r = manager(ctx -> {
            assertThat(ctx.stagingDir().resolve("static/new.js")).exists();
            assertThat(ctx.stagingDir().resolve("logs")).doesNotExist();
            throw new IllegalStateException("smoke test failed");
        }).update();

        assertThat(r.outcome()).isEqualTo(UpdateResult.Outcome.FAILED);
        assertThat(r.message()).contains("smoke test failed");
        assertProductionUntouched();
    }

    @Test
    void rejectsBrokenJarEvenIfChecksumMatches() throws Exception {
        write(release.resolve("app.jar"), "this is not a zip");
        publish("1.1.0");

        UpdateResult r = manager().update();

        assertThat(r.outcome()).isEqualTo(UpdateResult.Outcome.FAILED);
        assertThat(r.message()).contains("not a valid archive");
        assertProductionUntouched();
    }

    @Test
    void rejectsPathTraversal() throws Exception {
        props.getSignature().setRequired(false);
        String sha = io.github.nakpilse.selfupdater.verify.Hashing.sha256Hex(release.resolve("static/new.js"));
        write(release.resolve("manifest.json"), """
                {"version":"9.0.0","files":[{"path":"../evil.sh","url":"static/new.js","sha256":"%s"}]}
                """.formatted(sha));

        UpdateResult r = TestSupport.manager(props, null, List.of(), restarts).update();

        assertThat(r.outcome()).isEqualTo(UpdateResult.Outcome.FAILED);
        assertThat(r.message()).contains("..");
        assertThat(tmp.resolve("evil.sh")).doesNotExist();
        assertProductionUntouched();
    }

    @Test
    void reportsUpToDateAndIgnoresOlderVersions() throws Exception {
        publish("0.9.0");
        assertThat(manager().update().outcome()).isEqualTo(UpdateResult.Outcome.UP_TO_DATE);
        publish("1.0.0");
        assertThat(manager().check()).isEmpty();
    }

    @Test
    void prepareStagesWithoutInstalling() throws Exception {
        publish("1.1.0");
        UpdateManager m = manager();
        UpdateResult r = m.prepare();
        assertThat(r.outcome()).isEqualTo(UpdateResult.Outcome.STAGED);
        assertProductionUntouched();
        Map<String, Object> status = m.status();
        assertThat(status).containsEntry("stagedVersion", "1.1.0");
    }

    @Test
    void stagedLaunchTestPassesForHealthyApp() throws Exception {
        write(release.resolve("Health.java"), healthServer(0));
        publish("1.1.0");
        configureLaunch();

        UpdateResult r = manager().update();

        assertThat(r.outcome()).as(r.message()).isEqualTo(UpdateResult.Outcome.INSTALLED);
    }

    @Test
    void stagedLaunchTestBlocksAppThatCrashes() throws Exception {
        write(release.resolve("Health.java"), healthServer(1));
        publish("1.1.0");
        configureLaunch();

        UpdateResult r = manager().update();

        assertThat(r.outcome()).isEqualTo(UpdateResult.Outcome.FAILED);
        assertThat(r.message()).contains("exited with code 1");
        assertProductionUntouched();
    }

    private void configureLaunch() {
        SelfUpdaterProperties.Launch l = props.getValidation().getLaunch();
        l.setEnabled(true);
        l.setCommand(List.of("${java}", "Health.java", "${port}"));
        l.setTimeout(java.time.Duration.ofSeconds(60));
        l.setSoakTime(java.time.Duration.ofSeconds(1));
    }

    /** A tiny "application": serves {"status":"UP"} on /actuator/health, or exits with the given code. */
    private static String healthServer(int exitCode) {
        return """
                import com.sun.net.httpserver.HttpServer;
                import java.net.InetSocketAddress;
                public class Health {
                    public static void main(String[] a) throws Exception {
                        if (%d != 0) { System.out.println("boom: bad config"); System.exit(%d); }
                        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", Integer.parseInt(a[0])), 0);
                        s.createContext("/actuator/health", x -> {
                            byte[] b = "{\\"status\\":\\"UP\\"}".getBytes();
                            x.sendResponseHeaders(200, b.length);
                            x.getResponseBody().write(b);
                            x.close();
                        });
                        s.start();
                    }
                }
                """.formatted(exitCode, exitCode);
    }

    private void assertProductionUntouched() throws Exception {
        assertThat(jarContent(app.resolve("app.jar"))).isEqualTo("v1");
        assertThat(app.resolve("config/application.yml")).hasContent("greeting: old");
        assertThat(app.resolve("static/old.js")).hasContent("old()");
        assertThat(app.resolve("static/new.js")).doesNotExist();
        assertThat(restarts).isEmpty();
    }
}
