package io.github.nakpilse.selfupdater.validate;

import io.github.nakpilse.selfupdater.manifest.ManifestFile;
import io.github.nakpilse.selfupdater.stage.StagingService;
import io.github.nakpilse.selfupdater.verify.PathGuard;

/** Re-hashes every staged file right before install, catching corruption or tampering after download. */
public class StagedChecksumValidator implements UpdateValidator {

    @Override
    public void validate(ValidationContext ctx) throws Exception {
        for (ManifestFile f : ctx.manifest().files()) {
            StagingService.verify(f, PathGuard.resolveInside(ctx.stagingDir(), f.path()));
        }
    }
}
