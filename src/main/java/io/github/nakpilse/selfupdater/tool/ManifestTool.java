package io.github.nakpilse.selfupdater.tool;

import io.github.nakpilse.selfupdater.manifest.ManifestFile;
import io.github.nakpilse.selfupdater.manifest.ManifestParser;
import io.github.nakpilse.selfupdater.manifest.UpdateManifest;
import io.github.nakpilse.selfupdater.verify.Hashing;
import io.github.nakpilse.selfupdater.verify.SignatureVerifier;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Release-side command line tool, run from the library jar:
 *
 * <pre>
 * java -jar spring-boot-self-updater.jar keygen   --out keys/ [--algorithm Ed25519]
 * java -jar spring-boot-self-updater.jar manifest --dir release/ --version 1.4.0 [--base-url https://cdn/app/1.4.0/]
 *                                                 [--key keys/update-private.pem] [--notes "..."] [--remove a,b]
 *                                                 [--out release/manifest.json]
 * java -jar spring-boot-self-updater.jar verify   --manifest release/manifest.json --key keys/update-public.pem
 * </pre>
 */
public final class ManifestTool {

    private ManifestTool() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            usage();
            return;
        }
        Map<String, String> o = options(Arrays.copyOfRange(args, 1, args.length));
        String alg = o.getOrDefault("algorithm", "Ed25519");
        switch (args[0]) {
            case "keygen" -> keygen(Path.of(o.getOrDefault("out", ".")), alg);
            case "manifest" -> manifest(o, alg);
            case "verify" -> {
                byte[] data = Files.readAllBytes(Path.of(req(o, "manifest")));
                byte[] sig = Files.readAllBytes(Path.of(o.getOrDefault("signature", req(o, "manifest") + ".sig")));
                new SignatureVerifier(Files.readString(Path.of(req(o, "key"))), alg).verify(data, sig);
                ManifestParser.parse(data);
                System.out.println("OK: signature valid and manifest well-formed");
            }
            default -> usage();
        }
    }

    static void keygen(Path out, String alg) throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance(SignatureVerifier.keyAlgorithm(alg));
        if (alg.toUpperCase().contains("RSA")) g.initialize(3072);
        else if (alg.toUpperCase().contains("ECDSA")) g.initialize(256);
        KeyPair kp = g.generateKeyPair();
        Files.createDirectories(out);
        Files.writeString(out.resolve("update-private.pem"), SignatureVerifier.toPem("PRIVATE KEY", kp.getPrivate().getEncoded()));
        Files.writeString(out.resolve("update-public.pem"), SignatureVerifier.toPem("PUBLIC KEY", kp.getPublic().getEncoded()));
        System.out.println("Wrote " + out.resolve("update-private.pem") + " (keep secret, never ship it)");
        System.out.println("Wrote " + out.resolve("update-public.pem") + " (configure as self-updater.signature.public-key-location)");
    }

    static void manifest(Map<String, String> o, String alg) throws Exception {
        Path dir = Path.of(req(o, "dir")).toAbsolutePath().normalize();
        Path out = Path.of(o.getOrDefault("out", dir.resolve("manifest.json").toString())).toAbsolutePath().normalize();
        String base = o.getOrDefault("base-url", "");
        List<ManifestFile> files = new ArrayList<>();
        try (Stream<Path> s = Files.walk(dir)) {
            for (Path p : s.filter(Files::isRegularFile).sorted().toList()) {
                if (p.equals(out) || p.toString().equals(out + ".sig")) continue;
                String rel = dir.relativize(p).toString().replace('\\', '/');
                files.add(new ManifestFile(rel, base + rel, Hashing.sha256Hex(p), Files.size(p)));
            }
        }
        List<String> remove = o.containsKey("remove") ? List.of(o.get("remove").split(",")) : List.of();
        UpdateManifest m = new UpdateManifest(req(o, "version"), o.get("notes"), files, remove, Map.of());
        byte[] json = ManifestParser.toJson(m).getBytes(StandardCharsets.UTF_8);
        Files.write(out, json);
        System.out.println("Wrote " + out + " with " + files.size() + " file(s)");
        if (o.containsKey("key")) {
            byte[] sig = SignatureVerifier.sign(json, Files.readString(Path.of(o.get("key"))), alg);
            Files.write(Path.of(out + ".sig"), sig);
            System.out.println("Wrote " + out + ".sig (" + alg + ")");
        }
    }

    private static Map<String, String> options(String[] a) {
        Map<String, String> m = new HashMap<>();
        for (int k = 0; k < a.length; k++) {
            if (a[k].startsWith("--")) {
                String key = a[k].substring(2);
                String v = k + 1 < a.length && !a[k + 1].startsWith("--") ? a[++k] : "true";
                m.put(key, v);
            }
        }
        return m;
    }

    private static String req(Map<String, String> o, String k) {
        String v = o.get(k);
        if (v == null) throw new IllegalArgumentException("Missing --" + k);
        return v;
    }

    private static void usage() {
        System.out.println("""
                spring-boot-self-updater release tool
                  keygen   --out <dir> [--algorithm Ed25519|SHA256withRSA|SHA256withECDSA]
                  manifest --dir <release-dir> --version <v> [--base-url <url/>] [--key <private.pem>]
                           [--notes <text>] [--remove a,b] [--out <manifest.json>] [--algorithm ...]
                  verify   --manifest <manifest.json> --key <public.pem> [--signature <file>] [--algorithm ...]
                """);
    }
}
