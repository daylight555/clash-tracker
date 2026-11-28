import com.android.apksig.ApkSigner;
import com.android.apksig.ApkVerifier;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

public final class ClashTrackerUpdateSigner {
    private static final String KEY_ALIAS = "clash-tracker-update";

    public static void main(String[] args) throws Exception {
        if (args.length != 4) {
            throw new IllegalArgumentException("Expected input APK, output APK, key store, and password file");
        }

        Path input = Path.of(args[0]);
        Path output = Path.of(args[1]);
        Path keyStoreFile = Path.of(args[2]);
        Path passwordFile = Path.of(args[3]);
        if (input.toAbsolutePath().normalize().equals(output.toAbsolutePath().normalize())) {
            throw new IllegalArgumentException("Use a different file for the signed APK");
        }

        char[] password = Files.readString(passwordFile).strip().toCharArray();
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        PrivateKey key;
        X509Certificate certificate;
        try (InputStream keyStoreBytes = Files.newInputStream(keyStoreFile)) {
            keyStore.load(keyStoreBytes, password);
            key = (PrivateKey) keyStore.getKey(KEY_ALIAS, password);
            certificate = (X509Certificate) keyStore.getCertificate(KEY_ALIAS);
        } finally {
            Arrays.fill(password, '\u0000');
        }

        ApkSigner.SignerConfig signer = new ApkSigner.SignerConfig.Builder(
                KEY_ALIAS, key, List.of(certificate)).build();
        new ApkSigner.Builder(List.of(signer))
                .setInputApk(input.toFile())
                .setOutputApk(output.toFile())
                .setV1SigningEnabled(false)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(true)
                .setV4SigningEnabled(false)
                .setAlignmentPreserved(true)
                .setOtherSignersSignaturesPreserved(false)
                .build()
                .sign();

        ApkVerifier.Result result = new ApkVerifier.Builder(output.toFile()).build().verify();
        if (!result.isVerified() || !result.isVerifiedUsingV2Scheme()
                || !result.getSignerCertificates().equals(List.of(certificate))) {
            throw new IllegalStateException("APK signature verification failed: " + result.getAllErrors());
        }
        String certificateHash = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded()));
        System.out.printf("Verified %s. Signing certificate SHA-256 %s%n",
                output.getFileName(), certificateHash);
    }
}
