package io.github.nakpilse.selfupdater.verify;

import io.github.nakpilse.selfupdater.UpdateException;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * Verifies the detached signature of the update manifest. Because every file's SHA-256 is inside the manifest,
 * a valid manifest signature authenticates every downloaded file.
 *
 * <p>Supported algorithms: {@code Ed25519} (recommended), {@code SHA256withRSA}, {@code SHA256withECDSA}.
 */
public final class SignatureVerifier {

    private final PublicKey publicKey;
    private final String algorithm;

    public SignatureVerifier(String publicKeyPem, String algorithm) {
        this.algorithm = algorithm;
        this.publicKey = readPublicKey(publicKeyPem, algorithm);
    }

    public void verify(byte[] data, byte[] signatureFileContent) {
        byte[] sig;
        try {
            sig = Base64.getMimeDecoder().decode(new String(signatureFileContent).trim());
        } catch (IllegalArgumentException e) {
            throw new UpdateException("Manifest signature is not valid Base64", e);
        }
        try {
            Signature s = Signature.getInstance(algorithm);
            s.initVerify(publicKey);
            s.update(data);
            if (!s.verify(sig)) {
                throw new UpdateException("Manifest signature does not match the configured public key; update rejected");
            }
        } catch (GeneralSecurityException e) {
            throw new UpdateException("Manifest signature could not be verified: " + e.getMessage(), e);
        }
    }

    public static byte[] sign(byte[] data, String privateKeyPem, String algorithm) {
        try {
            KeyFactory kf = KeyFactory.getInstance(keyAlgorithm(algorithm));
            PrivateKey key = kf.generatePrivate(new PKCS8EncodedKeySpec(pemBody(privateKeyPem)));
            Signature s = Signature.getInstance(algorithm);
            s.initSign(key);
            s.update(data);
            return Base64.getEncoder().encode(s.sign());
        } catch (GeneralSecurityException e) {
            throw new UpdateException("Could not sign: " + e.getMessage(), e);
        }
    }

    static PublicKey readPublicKey(String pem, String algorithm) {
        try {
            return KeyFactory.getInstance(keyAlgorithm(algorithm)).generatePublic(new X509EncodedKeySpec(pemBody(pem)));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new UpdateException("Invalid public key for " + algorithm + ": " + e.getMessage(), e);
        }
    }

    public static String keyAlgorithm(String signatureAlgorithm) {
        String a = signatureAlgorithm.toUpperCase();
        if (a.contains("ED25519")) return "Ed25519";
        if (a.contains("ECDSA")) return "EC";
        if (a.contains("RSA")) return "RSA";
        throw new UpdateException("Unsupported signature algorithm: " + signatureAlgorithm);
    }

    private static byte[] pemBody(String pem) {
        String body = pem.replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
        return Base64.getDecoder().decode(body);
    }

    public static String toPem(String type, byte[] der) {
        return "-----BEGIN " + type + "-----\n" + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(der)
                + "\n-----END " + type + "-----\n";
    }
}
