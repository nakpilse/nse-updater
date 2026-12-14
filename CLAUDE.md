# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

`spring-boot-self-updater` (package `io.github.nakpilse.selfupdater`) is a Spring Boot starter **library**, not an app. It lets a host application download, verify, stage, test, install and roll back updates to its own files. It is Java 17 and Maven, built against Spring Boot 3.5 and also checked against Boot 4.x. README.md is the user-facing documentation, with the full list of properties.

## Commands

```bash
mvn test                                   # build + test against Spring Boot 3.5.x (default)
mvn -Pboot4 test                           # same tests against Spring Boot 4.2.x
mvn -Dtest=UpdateManagerTest test          # one test class
mvn -Dtest=UpdateManagerTest#rejectsPathTraversal test   # one test method
mvn install                                # install the jar locally for a host app to use
```

Changes must work on **both** Boot 3 and Boot 4. Run both profiles whenever you touch Spring APIs or auto-configuration.

The built jar's `Main-Class` is `tool.ManifestTool`, a release CLI with the `keygen`, `manifest` and `verify` subcommands. The tests call its `main` through reflection to create real key pairs and signed manifests.

## Architecture

**`UpdateManager`** runs the whole pipeline: fetch manifest → verify its signature → parse → compare versions → `StagingService.stage` → validators → `Installer.install` → `StateStore` update → `RestartStrategy.restart`. Every public operation goes through a non-reentrant `tryLock`, so a call made while another operation is running throws `UpdateException`. It does not wait. Listener callbacks are wrapped so that a failing listener never breaks an update.

**Trust model.** The manifest is the only object that is signed (`verify/SignatureVerifier`: Ed25519, RSA or ECDSA, as a detached `.sig`). Each file is trusted because the manifest records its size and SHA-256. Every path taken from a manifest or a journal must go through `verify/PathGuard.resolveInside(...)` so it cannot escape its root. Keep that rule in any new code that turns manifest paths into files on disk.

**Production is read-only until the install step.**
- `stage/StagingService` downloads into `.self-updater/downloads/<v>`, verifies each file, then builds a *complete* copy of the app in `.self-updater/staging/<v>`: the current app files (minus `staging.exclude` globs and the work dir) with the new files on top and the removed files deleted.
- `validate/*` validators run against the staging dir. The built-in ones, in order, are `StagedChecksumValidator`, `ArchiveValidator` (when `check-archives` is on) and `StagedLaunchValidator` (when launch is on; it starts the staged app in a separate process and polls its health URL). User `UpdateValidator` beans run after these. The order is set in `SelfUpdaterAutoConfiguration.selfUpdateManager`.
- `install/Installer` backs up the files it will touch to `backups/<id>/files`, writes `Journal` (`journal.txt`) with status `IN_PROGRESS`, swaps each file with `internal/FileOps.replaceAtomically` (a temp file plus a rename), re-hashes the result, and marks the journal `COMPLETE`. If anything fails, it rolls back from the journal. Rollback goes through the journal's REPLACED/ADDED/REMOVED entries.

**`boot/BootGuard`** is registered through `META-INF/spring.factories` as an `ApplicationListener`, **not** as a bean, so that it runs on `ApplicationEnvironmentPreparedEvent` before the context exists. It binds the properties itself with `Binder`. It restores an `IN_PROGRESS` (interrupted) install, counts failed starts of the pending version, rolls back and throws `BootGuardRollbackException` once `max-failed-starts` is reached, and confirms the pending version on `ApplicationReadyEvent`. Its order (`HIGHEST_PRECEDENCE + 20`) puts it after config data has loaded.

**Auto-configuration** is registered in `META-INF/spring/...AutoConfiguration.imports`. It is gated by `self-updater.enabled` (default true). All beans are `@ConditionalOnMissingBean`, so hosts can replace `UpdateSource`, `RestartStrategy`, `UpdaterPaths` or `UpdateManager`. The scheduler is created only when `schedule.enabled=true`. The Actuator endpoint (`actuate/SelfUpdaterEndpoint`, id `selfupdate`) is created only when Actuator is on the classpath, and Actuator is an `optional` dependency. If `signature.required=true` and there is no key, the context fails at startup.

**State on disk** is under `<app-dir>/.self-updater/`: `state.properties` (`state/StateStore`, which holds the installed version, the pending version and its backup id, the failed-start count and the last error), `staging/`, `downloads/` and `backups/<id>/`. `UpdaterPaths` resolves these paths. `currentVersion()` is the higher of the configured version or build-info version and the version installed according to the state file.

## Constraints to preserve

- **No runtime dependencies beyond Spring Boot and SLF4J.** JSON goes through `internal/MiniJson`, never Jackson, because Boot 3 uses Jackson 2 and Boot 4 uses Jackson 3. HTTP goes through `java.net` (`source/DefaultUpdateSource`). Version comparison is in `internal/Versions`.
- Any failure before `Installer.install` must leave the app dir byte-for-byte untouched. The tests assert this with `assertProductionUntouched()`.
- The staged launch process is started with `--self-updater.enabled=false` and `SELF_UPDATER_ENABLED=false`, so that the staged copy does not update itself.

## Tests

The tests use `@TempDir` app and release folders and `file:` manifest URLs, so they need no network. `TestSupport.manager(...)` wires an `UpdateManager` by hand, without Spring, and records restarts in a list. The staged launch tests use a single-file Java program (`Health.java`, started with `${java} Health.java ${port}`) as a fake app instead of a real Boot jar.
