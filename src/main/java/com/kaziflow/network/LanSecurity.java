package com.kaziflow.network;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Properties;
import javax.net.ssl.*;

/**
 * The LAN server's identity and the "connection code" a client computer is given. The code carries two things:
 * 16 bytes of the server certificate's SHA-256 (so the client knows it reached the right computer) and a 16-byte random
 * key (so the server knows the client was given the code). One code per server; a new code disconnects every client.
 */
public final class LanSecurity {
    private LanSecurity() {}

    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";   // 32 characters; no I, O, 0, 1
    private static final int PART = 16, CHARS = 52;                              // 32 bytes = 256 bits = 52 characters

    public record JoinCode(byte[] pin, byte[] key) {}
    public record ServerIdentity(SSLContext context, String joinCode, byte[] key) {}

    public static String encode(byte[] pin, byte[] key) {
        byte[] all = Arrays.copyOf(pin, PART * 2);
        System.arraycopy(key, 0, all, PART, PART);
        StringBuilder out = new StringBuilder();
        int buffer = 0, bits = 0, n = 0;
        for (int i = 0; i <= all.length; i++) {
            if (i < all.length) { buffer = (buffer << 8) | (all[i] & 0xFF); bits += 8; }
            else if (bits > 0) { buffer <<= 5 - bits; bits = 5; }
            while (bits >= 5) {
                if (n > 0 && n % 4 == 0) out.append('-');
                out.append(ALPHABET.charAt((buffer >> (bits - 5)) & 31));
                bits -= 5;
                n++;
            }
        }
        return out.toString();
    }

    public static JoinCode decode(String code) {
        String s = code == null ? "" : code.replaceAll("[\\s-]", "").toUpperCase(java.util.Locale.ROOT);
        if (s.isEmpty()) throw new IllegalArgumentException("Enter the connection code shown on the host computer.");
        if (s.length() != CHARS) throw new IllegalArgumentException("The connection code should have " + CHARS + " characters; this one has " + s.length() + ".");
        byte[] all = new byte[PART * 2];
        int buffer = 0, bits = 0, n = 0;
        for (char c : s.toCharArray()) {
            int v = ALPHABET.indexOf(c);
            if (v < 0) throw new IllegalArgumentException("The connection code cannot contain '" + c + "'.");
            buffer = ((buffer << 5) | v) & 0xFFFF;
            bits += 5;
            if (bits >= 8 && n < all.length) { all[n++] = (byte) (buffer >> (bits - 8)); bits -= 8; }
        }
        return new JoinCode(Arrays.copyOf(all, PART), Arrays.copyOfRange(all, PART, PART * 2));
    }

    private static byte[] pinOf(X509Certificate c) throws GeneralSecurityException {
        return Arrays.copyOf(MessageDigest.getInstance("SHA-256").digest(c.getEncoded()), PART);
    }

    private static Path store() { return Path.of(com.kaziflow.utils.AppPaths.dataDir(), "lan-server.p12"); }
    private static Path secrets() { return Path.of(com.kaziflow.utils.AppPaths.dataDir(), "lan-server.properties"); }

    /** Loads this computer's server identity, creating it the first time. */
    public static synchronized ServerIdentity server() throws GeneralSecurityException, IOException {
        if (!Files.exists(store()) || !Files.exists(secrets())) create();
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(secrets())) { p.load(in); }
        char[] password = p.getProperty("storePassword", "").toCharArray();
        byte[] key = java.util.Base64.getDecoder().decode(p.getProperty("key", ""));
        if (key.length != PART) throw new IOException("The LAN key file is damaged. Make a new connection code in Settings.");
        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(store())) { ks.load(in, password); }
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, password);
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), null, null);
        return new ServerIdentity(ctx, encode(pinOf((X509Certificate) ks.getCertificate("server")), key), key);
    }

    /** A new certificate and key: every client needs the new code. Restart the app for a running server to use it. */
    public static synchronized void create() throws GeneralSecurityException, IOException {
        SecureRandom random = new SecureRandom();
        byte[] key = new byte[PART], pass = new byte[24];
        random.nextBytes(key);
        random.nextBytes(pass);
        String password = java.util.Base64.getEncoder().encodeToString(pass);
        SelfSignedCert.Identity id = SelfSignedCert.create("LAN server");
        KeyStore ks = KeyStore.getInstance("PKCS12");
        ks.load(null, null);
        ks.setKeyEntry("server", id.key(), password.toCharArray(), new java.security.cert.Certificate[]{id.certificate()});
        Files.createDirectories(store().getParent());
        try (OutputStream out = Files.newOutputStream(store())) { ks.store(out, password.toCharArray()); }
        Properties p = new Properties();
        p.setProperty("storePassword", password);
        p.setProperty("key", java.util.Base64.getEncoder().encodeToString(key));
        try (OutputStream out = Files.newOutputStream(secrets())) { p.store(out, "LAN server secrets. Do not share or copy."); }
    }

    private static final java.util.Map<String, SSLContext> CLIENTS = new java.util.concurrent.ConcurrentHashMap<>();

    /** A client context that trusts exactly one certificate: the one whose fingerprint is in the connection code. */
    public static SSLContext client(byte[] pin) throws GeneralSecurityException {
        // Kept per fingerprint so later connections resume the TLS session: the app opens one connection per query.
        String cacheKey = java.util.Base64.getEncoder().encodeToString(pin);
        SSLContext cached = CLIENTS.get(cacheKey);
        if (cached != null) return cached;
        X509TrustManager pinned = new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] c, String t) throws CertificateException { throw new CertificateException("not a server"); }
            public void checkServerTrusted(X509Certificate[] c, String t) throws CertificateException {
                try {
                    if (c.length == 0 || !MessageDigest.isEqual(pin, pinOf(c[0]))) throw new CertificateException("certificate fingerprint mismatch");
                } catch (CertificateException e) { throw e; }
                catch (GeneralSecurityException e) { throw new CertificateException(e); }
            }
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        };
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(null, new TrustManager[]{pinned}, null);
        CLIENTS.put(cacheKey, ctx);
        return ctx;
    }
}
