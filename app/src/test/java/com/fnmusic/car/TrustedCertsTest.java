package com.fnmusic.car;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.junit.Test;

public class TrustedCertsTest {
    private static final String TEST_CERT_PEM =
            "-----BEGIN CERTIFICATE-----\n" +
            "MIICsjCCAZoCCQCV3AHhKv0tojANBgkqhkiG9w0BAQsFADAbMRkwFwYDVQQDDBB0\n" +
            "ZXN0LW5hcy5pbnZhbGlkMB4XDTI2MTIwNDE2NTI1OFoXDTM2MTIwMTE2NTI1OFow\n" +
            "GzEZMBcGA1UEAwwQdGVzdC1uYXMuaW52YWxpZDCCASIwDQYJKoZIhvcNAQEBBQAD\n" +
            "ggEPADCCAQoCggEBAOFe4/7V5H21SngI26kdl3hHEJFhruixSRy8mZUxlTp6A+CU\n" +
            "E9wP8ET3AJkU2ToYmlGZj+ZWaq0b0pbt2H1ubzTj1NdBNK5X4vu7tGBk4jSGwL7T\n" +
            "N+7G1XNg0yAZq5K8+LIKacMxpd2aSgQENZI06SS0TWd/u4Yf6RxvSvjMRxPExu7o\n" +
            "Jx0Lit6yGL+8vNDwy0EffxTcg84zaVfNI0LrhmxbWGgDi2BD7fyO24dW/ALGv5PX\n" +
            "AZo4z2wOCHJ+EWQ3WfaEqwwTMM7zW+W+qVCXuFr8J3g2WCKgBPSxX8XJG79XTC6M\n" +
            "3AsK30bgiGGyPDaprh5rqi6X1aiOu2npkvLKEDcCAwEAATANBgkqhkiG9w0BAQsF\n" +
            "AAOCAQEAsIVfAUoC4wmeohN4ZvgEmn9xDkbkDvyihqbUerdizSEyH7lnrgi1jFhN\n" +
            "XikEAz6UtRQIk3CuUyBzTnqiaO3YpQdUJgPxIhRZtQTcEziYLugYp6UnvoTbbrH6\n" +
            "A+j0HcrpGnrGwLINihPxekKLQDLGrdZFUrepfI9iy9bXwvlb+24k5jN8AFBVSuW2\n" +
            "WH9CgFhPSnJjMz1AEgloJNz38gJ49j+vEsjIAYIiV8Hxtr9GmAjnZ4cH+kbC2lP8\n" +
            "zdxfAiUMXzBZAB/QrEF3ZmC7TzE8OIP3ryxU1y65pcqNnY/YiGziwMxEXz8q762C\n" +
            "A93jluwwDF/9r1QhjHkOmBc01bDV+A==\n" +
            "-----END CERTIFICATE-----\n";

    @Test
    public void hostBoundPinningAcceptsOnlyPinnedHost() throws Exception {
        X509Certificate cert = parseCert(TEST_CERT_PEM);
        MemoryStore store = new MemoryStore();
        TrustedCerts certs = new TrustedCerts(store);

        assertFalse(certs.isTrusted("nas.local", cert));
        certs.trust("NAS.LOCAL", cert);

        assertTrue(certs.isTrusted("nas.local", cert));
        assertFalse(certs.isTrusted("other.local", cert));
        assertEquals(1, certs.count());
        assertEquals(1, certs.summaries().size());

        TrustedCerts reloaded = new TrustedCerts(store);
        assertTrue(reloaded.isTrusted("nas.local", cert));

        reloaded.clearAll();
        assertEquals(0, reloaded.count());
        assertFalse(reloaded.isTrusted("nas.local", cert));
    }

    @Test
    public void fingerprintFormattingIsColonSeparatedUppercase() throws Exception {
        X509Certificate cert = parseCert(TEST_CERT_PEM);
        String hex = TrustedCerts.sha256Hex(cert);
        assertEquals(64, hex.length());
        String formatted = TrustedCerts.formatFingerprint(hex);
        assertEquals(64 + 31, formatted.length());
        assertTrue(formatted.contains(":"));
    }

    static X509Certificate parseCert(String pem) throws Exception {
        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        return (X509Certificate) cf.generateCertificate(
                new ByteArrayInputStream(pem.getBytes(StandardCharsets.US_ASCII)));
    }

    static final class MemoryStore implements TrustedCerts.Store {
        private Map<String, Set<String>> data = new HashMap<>();

        @Override public Map<String, Set<String>> load() { return data; }
        @Override public void save(Map<String, Set<String>> entries) { data = entries; }
    }
}
