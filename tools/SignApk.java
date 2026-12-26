import com.android.apksig.ApkSigner;
import com.android.apksig.ApkVerifier;
import java.io.File;
import java.io.FileInputStream;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.HexFormat;
import java.util.List;
import java.util.Properties;

/**
 * Signs the unsigned release APK on a computer without the Android SDK, then verifies it.
 * usage: java -cp apksig.jar tools/SignApk.java unsigned.apk signed.apk signing.properties
 */
class SignApk {
    public static void main(String[] args) throws Exception {
        Properties settings = new Properties();
        try (FileInputStream in = new FileInputStream(args[2])) {
            settings.load(in);
        }
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (FileInputStream in = new FileInputStream(settings.getProperty("storeFile"))) {
            store.load(in, settings.getProperty("storePassword").toCharArray());
        }
        String alias = settings.getProperty("keyAlias");
        PrivateKey key = (PrivateKey) store.getKey(alias, settings.getProperty("keyPassword").toCharArray());
        X509Certificate certificate = (X509Certificate) store.getCertificate(alias);
        File signed = new File(args[1]);
        new ApkSigner.Builder(List.of(new ApkSigner.SignerConfig.Builder(alias, key, List.of(certificate)).build()))
            .setInputApk(new File(args[0]))
            .setOutputApk(signed)
            .build()
            .sign();
        ApkVerifier.Result result = new ApkVerifier.Builder(signed).build().verify();
        if (!result.isVerified()) throw new IllegalStateException("Signature check failed: " + result.getErrors());
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(result.getSignerCertificates().get(0).getEncoded());
        System.out.println("Signed and verified. Certificate SHA-256: " + HexFormat.of().formatHex(digest));
    }
}
