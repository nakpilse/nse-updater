package io.github.nakpilse.selfupdater.validate;

import io.github.nakpilse.selfupdater.SelfUpdaterProperties;
import io.github.nakpilse.selfupdater.UpdateException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Starts the staged application as a separate process on a spare port, waits for its health endpoint to answer
 * successfully (and stay healthy for the soak time), then stops it. Production is untouched if this fails.
 */
public class StagedLaunchValidator implements UpdateValidator {

    private static final Logger log = LoggerFactory.getLogger(StagedLaunchValidator.class);

    @Override
    public void validate(ValidationContext ctx) throws Exception {
        SelfUpdaterProperties.Launch cfg = ctx.properties().getValidation().getLaunch();
        int port = cfg.getPort() > 0 ? cfg.getPort() : freePort();
        Path staging = ctx.stagingDir();
        Path jar = staging.resolve(cfg.getJar());
        if (cfg.getCommand().stream().anyMatch(c -> c.contains("${jar}")) && !Files.exists(jar)) {
            throw new UpdateException("Staged launch test: " + cfg.getJar() + " not found in staging area");
        }
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        List<String> cmd = new ArrayList<>();
        for (String part : cfg.getCommand()) {
            cmd.add(part.replace("${java}", java)
                    .replace("${jar}", jar.toString())
                    .replace("${port}", String.valueOf(port))
                    .replace("${stagingDir}", staging.toString()));
        }
        cmd.addAll(cfg.getExtraArgs());
        Path logFile = staging.resolve("staged-launch.log");
        ProcessBuilder pb = new ProcessBuilder(cmd)
                .directory(staging.toFile())
                .redirectErrorStream(true)
                .redirectOutput(logFile.toFile());
        pb.environment().putAll(cfg.getEnvironment());
        pb.environment().put("SELF_UPDATER_ENABLED", "false");

        URI health = URI.create(cfg.getHealthUrl().replace("${port}", String.valueOf(port)));
        log.info("Test-running staged update: {} (health: {})", String.join(" ", cmd), health);
        Process process = pb.start();
        try {
            waitHealthy(process, health, cfg, logFile);
            log.info("Staged update passed its launch test");
        } finally {
            stop(process);
        }
    }

    private void waitHealthy(Process process, URI health, SelfUpdaterProperties.Launch cfg, Path logFile)
            throws InterruptedException {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        long deadline = System.nanoTime() + cfg.getTimeout().toNanos();
        long healthySince = -1;
        String lastProblem = "no response";
        while (System.nanoTime() < deadline) {
            if (!process.isAlive()) {
                throw new UpdateException("Staged application exited with code " + process.exitValue()
                        + " during the launch test. Log: " + logFile + tail(logFile));
            }
            String problem = probe(client, health, cfg.getExpectBodyContains());
            if (problem == null) {
                if (healthySince < 0) healthySince = System.nanoTime();
                if (System.nanoTime() - healthySince >= cfg.getSoakTime().toNanos()) return;
            } else {
                if (healthySince >= 0) {
                    throw new UpdateException("Staged application became unhealthy during soak: " + problem);
                }
                lastProblem = problem;
            }
            Thread.sleep(500);
        }
        throw new UpdateException("Staged application did not become healthy within " + cfg.getTimeout()
                + " (last: " + lastProblem + "). Log: " + logFile + tail(logFile));
    }

    private static String probe(HttpClient client, URI health, String expect) {
        try {
            HttpResponse<String> r = client.send(HttpRequest.newBuilder(health).timeout(Duration.ofSeconds(5)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() != 200) return "HTTP " + r.statusCode();
            if (expect != null && !expect.isEmpty() && !r.body().contains(expect)) {
                return "body does not contain '" + expect + "'";
            }
            return null;
        } catch (IOException e) {
            return e.getClass().getSimpleName();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "interrupted";
        }
    }

    private static void stop(Process p) {
        if (!p.isAlive()) return;
        p.descendants().forEach(ProcessHandle::destroy);
        p.destroy();
        try {
            if (!p.waitFor(20, TimeUnit.SECONDS)) {
                p.descendants().forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            p.destroyForcibly();
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0)) {
            s.setReuseAddress(true);
            return s.getLocalPort();
        }
    }

    private static String tail(Path log) {
        try {
            List<String> lines = Files.readAllLines(log);
            return "\n" + String.join("\n", lines.subList(Math.max(0, lines.size() - 20), lines.size()));
        } catch (IOException e) {
            return "";
        }
    }
}
