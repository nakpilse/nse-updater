# spring-boot-self-updater

A drop-in Spring Boot starter that updates your application's own files in a safe order:

1. **Download.** It fetches a release manifest and the files it lists, over `https://`, `http://` or `file:`.
2. **Check integrity.** It verifies the manifest's signature (Ed25519, RSA or ECDSA), then each file's **size and SHA-256**. Paths that try to escape the app folder are rejected.
3. **Stage in isolation.** It builds a complete copy of the app in `.self-updater/staging/`, made of your current files plus the new ones. Production is only read in this step.
4. **Test before production.** It runs validators on the staged copy: it re-checks the checksums, makes sure every jar/war/zip opens cleanly, and can **launch the staged app on a spare port and wait for `/actuator/health` to report UP**. Your own validator beans run too.
5. **Swap.** It backs up every file it will touch, writes a journal, then replaces the files one at a time with atomic renames and checks the hashes again.
6. **Roll back on failure.** If any step of the swap fails, it restores everything. If the new version then fails to start N times in a row, the boot guard restores the old version on its own. You can also roll back by hand with one call.

If anything fails before step 5, production is not touched.

Works with **Spring Boot 3.x and 4.x** on Java 17+. Tested against Boot 3.5.16 and 4.2.0. It has no runtime dependencies beyond Spring Boot itself (no Jackson, no HTTP client library).

---

## 1. Add it to your app

```bash
mvn install          # in this folder, or publish it to your own repo / GitHub Packages
```

```xml
<dependency>
    <groupId>io.github.nakpilse</groupId>
    <artifactId>spring-boot-self-updater</artifactId>
    <version>1.0.0-SNAPSHOT</version>
</dependency>
```

Optional, but recommended: `spring-boot-starter-actuator`, which gives you the health check used by the launch test and the `/actuator/selfupdate` endpoint. Also add the `build-info` goal of `spring-boot-maven-plugin`, so the updater knows the running version without any configuration.

## 2. Configure it

```yaml
self-updater:
  manifest-url: https://downloads.example.com/myapp/manifest.json
  app-dir: /opt/myapp                       # folder containing app.jar, config/, static/ ... (default: working dir)
  signature:
    required: true
    public-key-location: classpath:update-public.pem
  validation:
    launch:
      enabled: true                         # test-run the staged app before installing
      jar: app.jar
      extra-args: [ "--spring.profiles.active=update-test" ]
  restart:
    mode: exit                              # exit after install so systemd/Docker/K8s restarts the new version
  schedule:
    enabled: true
    interval: 6h
    auto-apply: false                       # false = only download+verify+stage on schedule; install on demand
  headers:
    Authorization: "Bearer ${UPDATE_TOKEN}"
```

## 3. Publish a release

The library jar doubles as a release tool:

```bash
# once: create a signing key pair. Keep the private key out of the app and out of git.
java -jar spring-boot-self-updater-1.0.0-SNAPSHOT.jar keygen --out keys/

# per release: put the files exactly as they should appear under app-dir into a folder, then
java -jar spring-boot-self-updater-1.0.0-SNAPSHOT.jar manifest \
     --dir release/ --version 1.4.0 --key keys/update-private.pem \
     [--base-url https://downloads.example.com/myapp/1.4.0/] [--remove static/old.js] [--notes "..."]

# optional check
java -jar spring-boot-self-updater-1.0.0-SNAPSHOT.jar verify --manifest release/manifest.json --key keys/update-public.pem
```

Upload `manifest.json`, `manifest.json.sig` and the files to any static host (S3, nginx, GitHub Releases, a file share). Relative `url`s are resolved against the manifest URL.

```json
{
  "version": "1.4.0",
  "releaseNotes": "Fixes invoice rounding",
  "files": [
    { "path": "app.jar", "url": "app.jar", "sha256": "9f2c…", "size": 23870006 },
    { "path": "config/application.yml", "url": "config/application.yml", "sha256": "41ab…", "size": 812 }
  ],
  "remove": [ "static/old.js" ]
}
```

Only the files listed in the manifest are replaced or removed. Everything else in `app-dir` stays as it is.

## 4. Trigger updates

```java
@Autowired UpdateManager updates;

updates.check();          // Optional<UpdateManifest>: is a newer, correctly signed version available?
updates.prepare();        // download + verify + stage, production untouched
updates.update();         // the whole pipeline; returns UpdateResult (INSTALLED / UP_TO_DATE / FAILED ...)
updates.rollback(null);   // restore the files replaced by the last install
updates.status();         // map with current version, last error, backups ...
```

You can also use Actuator. Add `selfupdate` to `management.endpoints.web.exposure.include` and **protect it with Spring Security**:

```
GET  /actuator/selfupdate            status
POST /actuator/selfupdate/check
POST /actuator/selfupdate/prepare
POST /actuator/selfupdate/update
POST /actuator/selfupdate/rollback
```

## 5. Add your own checks before production

Any `UpdateValidator` bean runs against the staged copy after the built-in checks. Throw an exception to reject the update:

```java
@Bean
UpdateValidator configMustKeepDatasource() {
    return ctx -> {
        String yml = Files.readString(ctx.stagingDir().resolve("config/application.yml"));
        if (!yml.contains("datasource")) throw new UpdateException("datasource config missing");
    };
}
```

`UpdateListener` beans get callbacks (`onUpdateAvailable`, `onStaged`, `onValidated`, `onInstalled`, `onFailed`, `onRolledBack`), for example to send Slack messages or record metrics. You can replace `UpdateSource` (to use a private S3 bucket, Nexus and so on) and `RestartStrategy` by declaring your own beans.

## How the staged launch test works

With `validation.launch.enabled=true`, the updater starts
`java -jar <staging>/app.jar --server.port=<free port> --self-updater.enabled=false <extra-args>`
with the staging folder as its working directory, so `config/` inside the staged copy is used. It then polls `http://127.0.0.1:<port>/actuator/health` until it gets HTTP 200 containing `UP`, keeps polling for `soak-time` (5s by default) to make sure the app stays healthy, and then stops it. The output goes to `staging/<version>/staged-launch.log`, and its last lines are included in the error if the test fails.

> ⚠️ The staged copy is a **real instance** of your app. Point it at safe resources with `extra-args`, for example
> `--spring.profiles.active=update-test`, a test database, or `--spring.flyway.enabled=false`, and disable
> schedulers or consumers that would act on production data. Customise `command` / `health-url` if you don't use Actuator.

## Restarts and automatic rollback

A running JVM keeps executing its old classes, so a new jar takes effect only after a restart.

* `restart.mode: none` (the default) installs the files and logs that a restart is needed.
* `restart.mode: exit` shuts the context down cleanly and exits with `restart.exit-code`. Run the app under a supervisor that restarts it: systemd `Restart=always`, Docker `restart: always`, or a Kubernetes pod.

**Boot guard.** On every start, before any bean is created:
* If an install was interrupted halfway (crash, power loss), it restores the backup.
* If a freshly installed version fails to reach `ApplicationReadyEvent` `restart.max-failed-starts` times in a row (2 by default), it restores the previous files and stops that start. The supervisor's next restart then runs the old version.
* When the new version reaches "ready", it is marked confirmed.

The guard runs inside the new version's JVM. If the new jar is so broken that the JVM can't load Spring Boot at all, roll back by copying `.self-updater/backups/<id>/files/*` back into place.

## Files on disk

```
<app-dir>/.self-updater/
  state.properties            installed / pending version, failed starts, last error
  staging/<version>/          complete candidate copy (kept until the next update)
  backups/<id>/journal.txt    what was replaced / added / removed, and the status
  backups/<id>/files/...      originals; the newest `keep-backups` (3) are kept
```

## All properties

| Property | Default | Meaning |
|---|---|---|
| `self-updater.enabled` | `true` | Master switch |
| `self-updater.manifest-url` | none | Manifest location (https/http/file) |
| `self-updater.signature-url` | `<manifest-url>.sig` | Detached signature location |
| `self-updater.current-version` | build-info version | Version of the running app |
| `self-updater.app-dir` | `.` | Production folder |
| `self-updater.work-dir` | `.self-updater` | Staging/backup/state folder (relative to app-dir) |
| `self-updater.allow-downgrade` | `false` | Install manifests that are older than the running version |
| `self-updater.headers.*` | none | HTTP headers sent with downloads |
| `self-updater.http-timeout` | `60s` | Connect/read timeout |
| `self-updater.keep-backups` | `3` | Backups retained |
| `self-updater.schedule.enabled` / `initial-delay` / `interval` / `auto-apply` | `false` / `1m` / `6h` / `false` | Background checks |
| `self-updater.signature.required` / `algorithm` / `public-key` / `public-key-location` | `false` / `Ed25519` / none / none | Manifest signing |
| `self-updater.staging.copy-current-files` / `exclude` | `true` / `logs/**, **/*.log, tmp/**` | What the staged copy contains |
| `self-updater.validation.check-archives` | `true` | Open every jar/war/zip |
| `self-updater.validation.launch.enabled` | `false` | Test-run the staged app |
| `…launch.jar` / `command` / `extra-args` / `environment` | `app.jar` / `${java} -jar ${jar} --server.port=${port} --self-updater.enabled=false` / none / none | How to start it |
| `…launch.health-url` / `expect-body-contains` / `port` / `timeout` / `soak-time` | `http://127.0.0.1:${port}/actuator/health` / `UP` / `0` (free port) / `2m` / `5s` | How to judge it |
| `self-updater.restart.mode` / `exit-code` / `delay` / `max-failed-starts` | `none` / `0` / `3s` / `2` | After install |

## Design choices

* **The manifest is the unit of trust.** A single signature over the manifest covers every file, because the manifest contains every file's hash. Files are hashed while streaming and checked against the declared size before the hash, so a server sending too many bytes is stopped early.
* **No Jackson dependency.** It has a small internal JSON parser, so it never conflicts with your app's Jackson version (Boot 3 uses Jackson 2, Boot 4 uses Jackson 3).
* **Each file is swapped atomically**, using a temp file plus a rename in the same directory. Swapping a whole set of files can't be atomic on a normal filesystem, so the journal and backup make the swap recoverable instead.
* **The staged copy is complete** (current files plus new files), so the launch test runs exactly what production will run.
* **Only one update runs at a time** in a JVM. Concurrent calls get an `UpdateException`.

## Building and testing

```bash
mvn test              # against Spring Boot 3.5
mvn -Pboot4 test      # against Spring Boot 4.2
```

The tests cover: install and rollback, a tampered file, a manifest signed with the wrong key, an edited manifest, a missing signature, a broken jar with a valid hash, path traversal, a validator veto, the staged launch test with healthy and crashing apps, rollback when the swap fails halfway, recovery from an interrupted install, the boot guard's automatic rollback, and the auto-configuration.
