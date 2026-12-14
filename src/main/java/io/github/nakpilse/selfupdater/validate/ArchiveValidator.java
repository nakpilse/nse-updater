package io.github.nakpilse.selfupdater.validate;

import io.github.nakpilse.selfupdater.UpdateException;
import io.github.nakpilse.selfupdater.manifest.ManifestFile;
import io.github.nakpilse.selfupdater.verify.PathGuard;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Opens each staged .jar/.war/.zip and reads every entry, so a truncated or broken archive is never installed. */
public class ArchiveValidator implements UpdateValidator {

    @Override
    public void validate(ValidationContext ctx) {
        for (ManifestFile f : ctx.manifest().files()) {
            String name = f.path().toLowerCase();
            if (name.endsWith(".jar") || name.endsWith(".war") || name.endsWith(".zip")) {
                check(PathGuard.resolveInside(ctx.stagingDir(), f.path()), f.path());
            }
        }
    }

    private static void check(Path file, String label) {
        byte[] buf = new byte[64 * 1024];
        try (ZipFile zip = new ZipFile(file.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            int count = 0;
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                count++;
                try (InputStream in = zip.getInputStream(e)) {
                    while (in.read(buf) > 0) {
                        // reading verifies each entry's CRC
                    }
                }
            }
            if (count == 0) throw new UpdateException(label + " is an empty archive");
        } catch (IOException e) {
            throw new UpdateException(label + " is not a valid archive: " + e.getMessage(), e);
        }
    }
}
