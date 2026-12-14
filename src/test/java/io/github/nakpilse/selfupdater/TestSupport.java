package io.github.nakpilse.selfupdater;

import io.github.nakpilse.selfupdater.install.Installer;
import io.github.nakpilse.selfupdater.restart.RestartStrategy;
import io.github.nakpilse.selfupdater.source.DefaultUpdateSource;
import io.github.nakpilse.selfupdater.state.StateStore;
import io.github.nakpilse.selfupdater.validate.ArchiveValidator;
import io.github.nakpilse.selfupdater.validate.StagedChecksumValidator;
import io.github.nakpilse.selfupdater.validate.StagedLaunchValidator;
import io.github.nakpilse.selfupdater.validate.UpdateValidator;
import io.github.nakpilse.selfupdater.verify.SignatureVerifier;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

final class TestSupport {

    private TestSupport() {
    }

    static void jar(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        try (OutputStream out = Files.newOutputStream(file); ZipOutputStream z = new ZipOutputStream(out)) {
            z.putNextEntry(new ZipEntry("version.txt"));
            z.write(content.getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
        }
    }

    static void write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    static String jarContent(Path jar) throws IOException {
        try (var z = new java.util.zip.ZipFile(jar.toFile())) {
            return new String(z.getInputStream(z.getEntry("version.txt")).readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    static UpdateManager manager(SelfUpdaterProperties p, String publicKeyPem, List<UpdateValidator> extra,
                                 List<String> restarts) {
        UpdaterPaths paths = UpdaterPaths.from(p);
        List<UpdateValidator> validators = new ArrayList<>();
        validators.add(new StagedChecksumValidator());
        validators.add(new ArchiveValidator());
        if (p.getValidation().getLaunch().isEnabled()) validators.add(new StagedLaunchValidator());
        validators.addAll(extra);
        RestartStrategy restart = restarts::add;
        return new UpdateManager(p, paths, new DefaultUpdateSource(p.getHeaders(), p.getHttpTimeout()),
                publicKeyPem == null ? null : new SignatureVerifier(publicKeyPem, p.getSignature().getAlgorithm()),
                validators, new Installer(paths), new StateStore(paths.stateFile()), restart, List.of(), () -> null);
    }
}
