import com.android.apksig.*;
import java.io.*;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.*;

class Sign {
    public static void main(String[] args) throws Exception {
        char[] password = "android".toCharArray();
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream input = new FileInputStream(args[0])) { store.load(input,password); }
        PrivateKey key = (PrivateKey) store.getKey("local-debug",password);
        X509Certificate cert = (X509Certificate) store.getCertificate("local-debug");
        if (args.length == 2) {
            var result = new ApkVerifier.Builder(new File(args[1])).build().verify();
            if (!result.isVerified() || result.getSignerCertificates().size() != 1
                    || !cert.equals(result.getSignerCertificates().get(0)))
                throw new IllegalStateException("Signature mismatch");
            System.out.println("Verified local-debug");
            return;
        }
        var signer = new ApkSigner.SignerConfig.Builder("local-debug",key,List.of(cert)).build();
        new ApkSigner.Builder(List.of(signer)).setInputApk(new File(args[1]))
                .setOutputApk(new File(args[2])).setMinSdkVersion(29)
                .setV1SigningEnabled(false).setV2SigningEnabled(true).build().sign();
        if (!new ApkVerifier.Builder(new File(args[2])).build().verify().isVerified())
            throw new IllegalStateException("APK signature verification failed");
    }
}
