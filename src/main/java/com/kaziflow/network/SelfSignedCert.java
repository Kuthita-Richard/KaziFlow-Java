package com.kaziflow.network;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

/**
 * A self-signed RSA certificate built with the JDK only (the packaged runtime has no keytool). Nothing trusts it by name:
 * the other side accepts it only when its SHA-256 fingerprint matches the one it was given. For the LAN server, and
 * reusable by the phone gateway.
 */
public final class SelfSignedCert {
    private SelfSignedCert() {}

    public record Identity(PrivateKey key, X509Certificate certificate) {}

    public static Identity create(String commonName) throws GeneralSecurityException {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        KeyPair pair = g.generateKeyPair();
        byte[] sha256WithRsa = seq(new byte[]{6, 9, 42, (byte) 134, 72, (byte) 134, (byte) 247, 13, 1, 1, 11}, new byte[]{5, 0});
        byte[] name = seq(tlv(0x31, seq(new byte[]{6, 3, 85, 4, 3}, tlv(0x0C, commonName.getBytes(StandardCharsets.UTF_8)))));
        ZonedDateTime now = ZonedDateTime.now(ZoneOffset.UTC);
        byte[] validity = seq(time(now.minusDays(1)), time(now.plusYears(20)));
        byte[] tbs = seq(tlv(0x02, new BigInteger(63, new SecureRandom()).add(BigInteger.ONE).toByteArray()),
                sha256WithRsa, name, validity, name, pair.getPublic().getEncoded());
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(pair.getPrivate());
        s.update(tbs);
        byte[] sig = s.sign();
        byte[] bits = new byte[sig.length + 1];
        System.arraycopy(sig, 0, bits, 1, sig.length);
        byte[] der = seq(tbs, sha256WithRsa, tlv(0x03, bits));
        X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(der));
        cert.verify(pair.getPublic());
        return new Identity(pair.getPrivate(), cert);
    }

    private static byte[] time(ZonedDateTime t) {   // GeneralizedTime
        return tlv(0x18, DateTimeFormatter.ofPattern("yyyyMMddHHmmss'Z'").format(t).getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] seq(byte[]... parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts) o.writeBytes(p);
        return tlv(0x30, o.toByteArray());
    }

    private static byte[] tlv(int tag, byte[] v) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(tag);
        if (v.length < 128) o.write(v.length);
        else if (v.length < 256) { o.write(0x81); o.write(v.length); }
        else { o.write(0x82); o.write(v.length >> 8); o.write(v.length & 0xFF); }
        o.writeBytes(v);
        return o.toByteArray();
    }
}
