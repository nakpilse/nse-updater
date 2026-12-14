package io.github.nakpilse.selfupdater;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Configuration under {@code self-updater.*}. */
@ConfigurationProperties(prefix = "self-updater")
public class SelfUpdaterProperties {

    /** Master switch. Nothing is created when false. */
    private boolean enabled = true;

    /** URL of the update manifest (https://, http:// or file:). Required for checks to run. */
    private String manifestUrl;

    /** URL of the detached manifest signature. Defaults to {@code <manifest-url>.sig}. */
    private String signatureUrl;

    /** Version currently running. Defaults to the version recorded by the last install, then build-info, then "0". */
    private String currentVersion;

    /** Directory holding the files that updates replace (the "production" directory). Defaults to the working directory. */
    private String appDir = ".";

    /** Working directory for downloads, staging, backups and state. Relative paths resolve against app-dir. */
    private String workDir = ".self-updater";

    /** Allow installing a manifest version that is not newer than the current version. */
    private boolean allowDowngrade = false;

    /** Extra HTTP headers sent with every request (e.g. Authorization). */
    private Map<String, String> headers = new LinkedHashMap<>();

    /** Connect / read timeout for downloads. */
    private Duration httpTimeout = Duration.ofSeconds(60);

    /** Number of old backups to keep. */
    private int keepBackups = 3;

    private final Schedule schedule = new Schedule();
    private final Signature signature = new Signature();
    private final Staging staging = new Staging();
    private final Validation validation = new Validation();
    private final Restart restart = new Restart();

    public static class Schedule {
        /** Run checks automatically. */
        private boolean enabled = false;
        /** Delay before the first automatic check. */
        private Duration initialDelay = Duration.ofMinutes(1);
        /** Interval between automatic checks. */
        private Duration interval = Duration.ofHours(6);
        /** When true, a scheduled check also stages, validates and installs. When false it only downloads, verifies and stages. */
        private boolean autoApply = false;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public Duration getInitialDelay() { return initialDelay; }
        public void setInitialDelay(Duration initialDelay) { this.initialDelay = initialDelay; }
        public Duration getInterval() { return interval; }
        public void setInterval(Duration interval) { this.interval = interval; }
        public boolean isAutoApply() { return autoApply; }
        public void setAutoApply(boolean autoApply) { this.autoApply = autoApply; }
    }

    public static class Signature {
        /** Reject updates whose manifest is not signed by public-key. Strongly recommended in production. */
        private boolean required = false;
        /** Signature algorithm: Ed25519, SHA256withRSA or SHA256withECDSA. */
        private String algorithm = "Ed25519";
        /** PEM encoded public key (X.509 SubjectPublicKeyInfo). Either this or public-key-location. */
        private String publicKey;
        /** Spring resource location of the PEM public key, e.g. classpath:update-key.pub or file:/etc/app/update.pub. */
        private String publicKeyLocation;

        public boolean isRequired() { return required; }
        public void setRequired(boolean required) { this.required = required; }
        public String getAlgorithm() { return algorithm; }
        public void setAlgorithm(String algorithm) { this.algorithm = algorithm; }
        public String getPublicKey() { return publicKey; }
        public void setPublicKey(String publicKey) { this.publicKey = publicKey; }
        public String getPublicKeyLocation() { return publicKeyLocation; }
        public void setPublicKeyLocation(String publicKeyLocation) { this.publicKeyLocation = publicKeyLocation; }
    }

    public static class Staging {
        /** Copy the current application files into the staging area so the staged app is complete (needed for a launch test). */
        private boolean copyCurrentFiles = true;
        /** Glob patterns (relative to app-dir) that are NOT copied into staging. The work dir is always excluded. */
        private List<String> exclude = new ArrayList<>(List.of("logs/**", "**/*.log", "tmp/**"));

        public boolean isCopyCurrentFiles() { return copyCurrentFiles; }
        public void setCopyCurrentFiles(boolean copyCurrentFiles) { this.copyCurrentFiles = copyCurrentFiles; }
        public List<String> getExclude() { return exclude; }
        public void setExclude(List<String> exclude) { this.exclude = exclude; }
    }

    public static class Validation {
        /** Open every staged .jar/.war/.zip and check that it is a readable archive. */
        private boolean checkArchives = true;
        private final Launch launch = new Launch();

        public boolean isCheckArchives() { return checkArchives; }
        public void setCheckArchives(boolean checkArchives) { this.checkArchives = checkArchives; }
        public Launch getLaunch() { return launch; }
    }

    /** Test-run the staged application in a separate process and wait for its health check before touching production. */
    public static class Launch {
        private boolean enabled = false;
        /** Path of the executable jar relative to app-dir, substituted for ${jar}. */
        private String jar = "app.jar";
        /**
         * Command used to start the staged copy. Placeholders: ${java}, ${jar}, ${port}, ${stagingDir}.
         * The process runs with the staging directory as its working directory.
         */
        private List<String> command = new ArrayList<>(List.of(
                "${java}", "-jar", "${jar}", "--server.port=${port}", "--self-updater.enabled=false"));
        /** Extra arguments appended to the command, e.g. --spring.profiles.active=update-test. */
        private List<String> extraArgs = new ArrayList<>();
        /** Extra environment variables for the staged process. */
        private Map<String, String> environment = new LinkedHashMap<>();
        /** URL polled until it answers HTTP 200. Placeholder ${port}. */
        private String healthUrl = "http://127.0.0.1:${port}/actuator/health";
        /** If set, the health response body must contain this text. */
        private String expectBodyContains = "UP";
        /** Port given to the staged app; 0 picks a free port. */
        private int port = 0;
        /** How long to wait for the staged app to become healthy. */
        private Duration timeout = Duration.ofMinutes(2);
        /** How long the app must stay healthy after the first successful check. */
        private Duration soakTime = Duration.ofSeconds(5);

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public String getJar() { return jar; }
        public void setJar(String jar) { this.jar = jar; }
        public List<String> getCommand() { return command; }
        public void setCommand(List<String> command) { this.command = command; }
        public List<String> getExtraArgs() { return extraArgs; }
        public void setExtraArgs(List<String> extraArgs) { this.extraArgs = extraArgs; }
        public Map<String, String> getEnvironment() { return environment; }
        public void setEnvironment(Map<String, String> environment) { this.environment = environment; }
        public String getHealthUrl() { return healthUrl; }
        public void setHealthUrl(String healthUrl) { this.healthUrl = healthUrl; }
        public String getExpectBodyContains() { return expectBodyContains; }
        public void setExpectBodyContains(String expectBodyContains) { this.expectBodyContains = expectBodyContains; }
        public int getPort() { return port; }
        public void setPort(int port) { this.port = port; }
        public Duration getTimeout() { return timeout; }
        public void setTimeout(Duration timeout) { this.timeout = timeout; }
        public Duration getSoakTime() { return soakTime; }
        public void setSoakTime(Duration soakTime) { this.soakTime = soakTime; }
    }

    public static class Restart {
        /** What to do after a successful install: NONE (log only), EXIT (exit so a supervisor restarts the new version). */
        private RestartMode mode = RestartMode.NONE;
        /** Exit code used by mode EXIT. */
        private int exitCode = 0;
        /** Delay before exiting so in-flight HTTP responses can complete. */
        private Duration delay = Duration.ofSeconds(3);
        /**
         * Boot guard: if the new version fails to reach "ready" this many starts in a row,
         * the previous version is restored automatically and the process exits for another restart. 0 disables.
         */
        private int maxFailedStarts = 2;

        public RestartMode getMode() { return mode; }
        public void setMode(RestartMode mode) { this.mode = mode; }
        public int getExitCode() { return exitCode; }
        public void setExitCode(int exitCode) { this.exitCode = exitCode; }
        public Duration getDelay() { return delay; }
        public void setDelay(Duration delay) { this.delay = delay; }
        public int getMaxFailedStarts() { return maxFailedStarts; }
        public void setMaxFailedStarts(int maxFailedStarts) { this.maxFailedStarts = maxFailedStarts; }
    }

    public enum RestartMode { NONE, EXIT }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getManifestUrl() { return manifestUrl; }
    public void setManifestUrl(String manifestUrl) { this.manifestUrl = manifestUrl; }
    public String getSignatureUrl() { return signatureUrl; }
    public void setSignatureUrl(String signatureUrl) { this.signatureUrl = signatureUrl; }
    public String getCurrentVersion() { return currentVersion; }
    public void setCurrentVersion(String currentVersion) { this.currentVersion = currentVersion; }
    public String getAppDir() { return appDir; }
    public void setAppDir(String appDir) { this.appDir = appDir; }
    public String getWorkDir() { return workDir; }
    public void setWorkDir(String workDir) { this.workDir = workDir; }
    public boolean isAllowDowngrade() { return allowDowngrade; }
    public void setAllowDowngrade(boolean allowDowngrade) { this.allowDowngrade = allowDowngrade; }
    public Map<String, String> getHeaders() { return headers; }
    public void setHeaders(Map<String, String> headers) { this.headers = headers; }
    public Duration getHttpTimeout() { return httpTimeout; }
    public void setHttpTimeout(Duration httpTimeout) { this.httpTimeout = httpTimeout; }
    public int getKeepBackups() { return keepBackups; }
    public void setKeepBackups(int keepBackups) { this.keepBackups = keepBackups; }
    public Schedule getSchedule() { return schedule; }
    public Signature getSignature() { return signature; }
    public Staging getStaging() { return staging; }
    public Validation getValidation() { return validation; }
    public Restart getRestart() { return restart; }
}
