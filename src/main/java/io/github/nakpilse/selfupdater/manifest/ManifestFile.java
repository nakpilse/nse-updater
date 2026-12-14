package io.github.nakpilse.selfupdater.manifest;

/**
 * One file delivered by an update.
 *
 * @param path   path relative to the application directory, using '/' separators (e.g. {@code app.jar}, {@code config/application.yml})
 * @param url    where to download it from; may be relative to the manifest URL
 * @param sha256 expected lowercase hex SHA-256 of the file
 * @param size   expected size in bytes, or -1 if not declared
 */
public record ManifestFile(String path, String url, String sha256, long size) {
}
