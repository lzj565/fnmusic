package com.fnmusic.car;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.BufferedReader;
import java.io.File;
import java.nio.file.Files;
import java.util.concurrent.*;
import okhttp3.mockwebserver.SocketPolicy;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.Collections;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.Buffer;
import org.junit.Test;

public class HttpClientsAndRelayTest {
    // Self-signed cert for test-nas.invalid (mismatches localhost & untrusted issuer).
    private static final String CERT_A_PEM =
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

    private static final String KEY_A_PEM =
            "-----BEGIN PRIVATE KEY-----\n" +
            "MIIEvgIBADANBgkqhkiG9w0BAQEFAASCBKgwggSkAgEAAoIBAQDhXuP+1eR9tUp4\n" +
            "CNupHZd4RxCRYa7osUkcvJmVMZU6egPglBPcD/BE9wCZFNk6GJpRmY/mVmqtG9KW\n" +
            "7dh9bm8049TXQTSuV+L7u7RgZOI0hsC+0zfuxtVzYNMgGauSvPiyCmnDMaXdmkoE\n" +
            "BDWSNOkktE1nf7uGH+kcb0r4zEcTxMbu6CcdC4reshi/vLzQ8MtBH38U3IPOM2lX\n" +
            "zSNC64ZsW1hoA4tgQ+38jtuHVvwCxr+T1wGaOM9sDghyfhFkN1n2hKsMEzDO81vl\n" +
            "vqlQl7ha/Cd4NlgioAT0sV/FyRu/V0wujNwLCt9G4Ihhsjw2qa4ea6oul9Wojrtp\n" +
            "6ZLyyhA3AgMBAAECggEBAJFPrZHSN9EV4z4h9//CpLdYmsYiRbSjGpD8ycn4fk+F\n" +
            "/JoA4A0z+ad921TYrHdZBac3bCEH9yBGoDHQiZXWbr2baNChqmX/JMtK67J7WZ6k\n" +
            "hAKGDbpXWala9MXtx0KFtZSWQjso99k6ch7E2AW9N9YCqyXgpfiE+rjqyVxB2lJT\n" +
            "iFj+LAw7GJZBiKgwYfJTYJ9AmEhH2X15qlHoHE9B5gGq6wr2FCUpSuMc7pxM095i\n" +
            "iAzXJEXwTWZoL/fTNbxSYzQ8VDJsQY7KCIKHEnXrSxWRhKIn84BNTtU5OFwubIN3\n" +
            "6xGebzYNVKO3RYqfeVNFaWSqSHvo1FaCkUlVBBX3Q4ECgYEA9kM8bsk0NsQJfiFA\n" +
            "h0cV203RpHVj8zzvaJ3Sfe+sIjXeBRToJJHOn68rPPmjogYmJZWzxI64b29hwebi\n" +
            "Ofs3e+To/2BRwnKy5kwDIBkKZh0J21QYyDweAZjMdQia1KkBSgpeMGICvAROFKTo\n" +
            "4a8W3BIprXB2c2h5BMZj4i2ABh0CgYEA6kgtlGY3EbJk84tueu0VFEjKqHRukeRq\n" +
            "Pn/myQx/VdhcrdMNQTmufvwD1tDOTEBYQCPApp9kupQlNZT989B5hW6R1EscVIJf\n" +
            "h9hBwgm3YlPfuK8Kh2rRBMww1II0VO/sdQvLZ/lQMOvXglzjsgsehWjnRnifGrfB\n" +
            "VaI5Uq3cD2MCgYBMRaLQBU1AsRLnl9DulRu14rJNp3Yfff4AfvEUxEiiB+EN3d3Q\n" +
            "hcBjQNO5fPArXJAwD9+vvyxshyjV73ad0qrqmol3nxNzkCbMoTpOlLLd0Zyd67wJ\n" +
            "OGVqxTJ+BP4/Y2Dc1704awLBzOuKBVGDpMEFxDJYX36wW+kvi2qgQMtoGQKBgFTr\n" +
            "YrIWtsFQY20vzhT6mJhopiSXR3jUTXpoC/Q19nXcXgOXq4dH7CsVGCMmPpC/Bf4B\n" +
            "t5Pt1KoYhsA8SCy3FUU7RdqoexVayFvKFFPMB8+5TS95KxzYp/jQNqbgpy1eZdwr\n" +
            "MUh3wwxogA49sz7W7vI2ixYtJKafkpGCorqIUGq3AoGBALS33xElyDgR84qEgNya\n" +
            "qub/dacjMptbxgf/FLzcuaawkB/JurSz4DCVYxBPgGc0gzUEL0Y5JKbuMXGRQd9L\n" +
            "SLQMlrXknHkRyqagQ+M1X5pss3sGJsFrHrfhCOAGyoTIR6IHfaWA2py3mTSJDem7\n" +
            "UAeDqio7W1RDSV0qoF0Ip6gT\n" +
            "-----END PRIVATE KEY-----\n";

    // Self-signed cert with SAN DNS:localhost, IP:127.0.0.1 for bundled CA & relay tests.
    private static final String CERT_B_PEM =
            "-----BEGIN CERTIFICATE-----\n" +
            "MIICyTCCAbGgAwIBAgIJALldY2moTS88MA0GCSqGSIb3DQEBCwUAMBQxEjAQBgNV\n" +
            "BAMMCWxvY2FsaG9zdDAeFw0yNjEyMDQxNjUyNThaFw0zNjEyMDExNjUyNThaMBQx\n" +
            "EjAQBgNVBAMMCWxvY2FsaG9zdDCCASIwDQYJKoZIhvcNAQEBBQADggEPADCCAQoC\n" +
            "ggEBAOWV2/9lgd1b4j/uIriWD40WCGcUEHeNW2/KkwKElcrnuGeUa0QhrDu4TtBu\n" +
            "Cml4MPfpZd+CYbuQIaaWSK+E5Rhkx69PaLenT4E/LOubCdVm4ZbPe0lsalWGGg23\n" +
            "ATpOb0kLTCEonjHMkOasiFq+eERklfSa/HakdRPwlPNCVcL3ikPwcpt9KeNG45r4\n" +
            "s+3Z/l/OkZoJhXuBbsQaOfWezYBDWwdkHQc3aN8JiWYcmU8XJRQZre7+Dl5CfmKz\n" +
            "/e/JpIKGeIs1gVvMmfimX6Kj4Q1Ys+xMV5tutShTRvtb+Fgkes9noXo4M5rh90rr\n" +
            "p5tE2K2NrYGwYE3E6dh8NHzowRUCAwEAAaMeMBwwGgYDVR0RBBMwEYIJbG9jYWxo\n" +
            "b3N0hwR/AAABMA0GCSqGSIb3DQEBCwUAA4IBAQALCBTuq2UJGgmwtkKnsuu1jGOX\n" +
            "xc3CSClKIMnB9+BansIoHa170uZtY3Q1iwVM19jkwkjttNG3OF1Qmnf9OffRC3aV\n" +
            "r/cYsyR9MII89fJ/TByFvDfDlzmTfiLoIraMqnBJnvLhADh/x0/IGBzRDnHorpq8\n" +
            "jvZbH1/1tSF5VaodB8uUF1/QUDAeFxT8uKAL8WFAfZGVd6yvT3UFDb9Ja9+0o/yC\n" +
            "uNOI/i/NwUS+fxi22Q7oOd+njl8t7/88avQ5g8ezO+Rl6ZzzYSLOtiX1aeknkGoH\n" +
            "/9MvOtim9C8z5c5fbKSchbc0+TjkGgCWkNrb/VlbjEFeRkVPJ3NOfBAaFGJS\n" +
            "-----END CERTIFICATE-----\n";

    private static final String KEY_B_PEM =
            "-----BEGIN PRIVATE KEY-----\n" +
            "MIIEvQIBADANBgkqhkiG9w0BAQEFAASCBKcwggSjAgEAAoIBAQDlldv/ZYHdW+I/\n" +
            "7iK4lg+NFghnFBB3jVtvypMChJXK57hnlGtEIaw7uE7QbgppeDD36WXfgmG7kCGm\n" +
            "lkivhOUYZMevT2i3p0+BPyzrmwnVZuGWz3tJbGpVhhoNtwE6Tm9JC0whKJ4xzJDm\n" +
            "rIhavnhEZJX0mvx2pHUT8JTzQlXC94pD8HKbfSnjRuOa+LPt2f5fzpGaCYV7gW7E\n" +
            "Gjn1ns2AQ1sHZB0HN2jfCYlmHJlPFyUUGa3u/g5eQn5is/3vyaSChniLNYFbzJn4\n" +
            "pl+io+ENWLPsTFebbrUoU0b7W/hYJHrPZ6F6ODOa4fdK66ebRNitja2BsGBNxOnY\n" +
            "fDR86MEVAgMBAAECggEAPojaOq+wdtX/Q4Cezn55T+mvcjxB2/6R6FpaPrZUgscp\n" +
            "MHV53j35xu6F8Tn39hB57h0R1ZaS/l7c+541wDFHoaRZy8Oqd1PIUSEfIDHDtO/o\n" +
            "BIcRQseYEyGK2S9+0x3oLBI6s1F3/YKF+X8HSQhWg/KN8emBWOOkzECcocHw0EDO\n" +
            "t49HT+Zg/aEt6UoEs1VglGoOUjDglKAY7MdonOjRVTQ/XQaZtR1s4If6M0pzqbNi\n" +
            "AqzIVn0kN/hVvFW9sWsji+ix4ddl/QZHYX1+B1YYgdC2uVTz7C6VKUzHYxoytvX8\n" +
            "1fH54EYI5yIlNywk/kejIAZDgAzASZDBfA1HsDZnAQKBgQD4+USwCIbWEV/RuJVn\n" +
            "oPbIBFyV42AYEeKCbYYlrc9dBotOvU3Q+2WzDPiXjWW3htCpnNNnIPei5orPEfWf\n" +
            "/WPs4G3g+y408wpt/V16+RLp1kp/Sy9B6uX/JC9VvwSDSfhT3AwGFIrChchkV5oE\n" +
            "vIFqr32/7khxVfCUbQD8IOW31QKBgQDsEIS9fqyaLSp26NP158/AwA1XplMc0tvz\n" +
            "R+56lYvchQ3mJycxysChW0+eUjOQDRjIKQ/hmNA3G3f8kyKjbSh7ZoyOSmnhZ8s3\n" +
            "EggB5EMNu0pB9zxNITQYNdF43BADal/lq/FUNIhL0n/6Rbd7r0WCrUnbndBb+7rD\n" +
            "WIpTK37EQQKBgBXe577C8P1LB2zH1zAEPslxQKTWFXHn2Er2zgrvSsD0OzaOgJB0\n" +
            "FQn2gLvnauEFUb0kjpmHltlTgSwRes80FhwP1vcleXijRO5GjHip+pRaA69M7njO\n" +
            "5qdUCWhx4DacP9k2AkRid5IA6IqP+3KhEIlLozNB/lEeaITRUn3TcfqFAoGAOr+p\n" +
            "qVc7MWuII+uxxIMaawfgyi10hbncT2FZclyBYDIk0WBxGq0w33dQC0C94F3CCx5c\n" +
            "+3ICb5SAefVMK4vhBUTyOf8+9n/UTTJJl97s6R/xTRVwhml7A4NxTDjIK3FvyELQ\n" +
            "XnpsaSJMA0cScM+f5vOla+iMkDfHtRH16tjqRYECgYEArpxbIiZe+nlPZqlL/ei1\n" +
            "2TawcRcUCdLh+ezYfHhupTIL8l7lnhkU1hojJNfjWLOqMy/i8xiZ3AgIaABdfPJ/\n" +
            "BnD01QY0Nw2TfhF3GOyodhUknokx6s1RKaiuSR3n8o4dKKe51fln+1idc3Rnr/66\n" +
            "0lW8tJsJJ5k7QobneA6Oj+A=\n" +
            "-----END PRIVATE KEY-----\n";

    @Test
    public void untrustedSelfSignedCertIsCapturedAndPinnedPerHost() throws Exception {
        TrustedCerts certs = new TrustedCerts(new TrustedCertsTest.MemoryStore());
        HttpClients.initForTest(certs, Collections.emptyList());

        try (MockWebServer server = new MockWebServer()) {
            server.useHttps(serverSocketFactory(CERT_A_PEM, KEY_A_PEM), false);
            server.enqueue(new MockResponse().setBody("ok"));
            server.enqueue(new MockResponse().setBody("ok"));
            server.start();

            String localhostUrl = "https://localhost:" + server.getPort() + "/ping";
            try (Response ignored = HttpClients.get().apiClient()
                    .newCall(new Request.Builder().url(localhostUrl).build()).execute()) {
                fail("Expected UntrustedTlsException");
            } catch (HttpClients.UntrustedTlsException expected) {
                assertTrue(TlsProblem.canOfferTrust(expected));
                assertEquals("localhost", expected.host);
                assertFalse(expected.hostnameMismatch);
                certs.trust(expected.host, expected.certificate);
            }

            try (Response ok = HttpClients.get().apiClient()
                    .newCall(new Request.Builder().url(localhostUrl).build()).execute()) {
                assertEquals(200, ok.code());
                assertEquals("ok", ok.body().string());
            }

            String ipUrl = "https://127.0.0.1:" + server.getPort() + "/ping";
            try (Response ignored = HttpClients.get().apiClient()
                    .newCall(new Request.Builder().url(ipUrl).build()).execute()) {
                fail("Expected host-pinned rejection for 127.0.0.1");
            } catch (HttpClients.UntrustedTlsException expected) {
                assertEquals("127.0.0.1", expected.host);
                assertFalse(expected.hostnameMismatch);
            }
        }
    }

    @Test
    public void hostnameMismatchWithTrustedCaIsCapturedAndCanBePinned() throws Exception {
        TrustedCerts certs = new TrustedCerts(new TrustedCertsTest.MemoryStore());
        InputStream caStream = new ByteArrayInputStream(CERT_A_PEM.getBytes(StandardCharsets.US_ASCII));
        HttpClients.initForTest(certs, Collections.singletonList(caStream));

        try (MockWebServer server = new MockWebServer()) {
            server.useHttps(serverSocketFactory(CERT_A_PEM, KEY_A_PEM), false);
            server.enqueue(new MockResponse().setBody("pinned-host-ok"));
            server.start();

            String localhostUrl = "https://localhost:" + server.getPort() + "/ping";
            try (Response ignored = HttpClients.get().apiClient()
                    .newCall(new Request.Builder().url(localhostUrl).build()).execute()) {
                fail("Expected hostname mismatch UntrustedTlsException");
            } catch (HttpClients.UntrustedTlsException expected) {
                assertEquals("localhost", expected.host);
                assertTrue(expected.hostnameMismatch);
                assertTrue(TlsProblem.canOfferTrust(expected));
                certs.trust(expected.host, expected.certificate);
            }

            try (Response ok = HttpClients.get().apiClient()
                    .newCall(new Request.Builder().url(localhostUrl).build()).execute()) {
                assertEquals(200, ok.code());
                assertEquals("pinned-host-ok", ok.body().string());
            }
        }
    }

    @Test
    public void bundledCaAndHttpsAudioRelayServeGetRangeAndHead() throws Exception {
        TrustedCerts certs = new TrustedCerts(new TrustedCertsTest.MemoryStore());
        InputStream caStream = new ByteArrayInputStream(CERT_B_PEM.getBytes(StandardCharsets.US_ASCII));
        HttpClients.initForTest(certs, Collections.singletonList(caStream));

        try (MockWebServer server = new MockWebServer()) {
            server.useHttps(serverSocketFactory(CERT_B_PEM, KEY_B_PEM), false);
            server.enqueue(new MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "audio/mpeg")
                    .setHeader("Accept-Ranges", "bytes")
                    .setBody("0123456789"));
            server.enqueue(new MockResponse()
                    .setResponseCode(206)
                    .setHeader("Content-Type", "audio/mpeg")
                    .setHeader("Content-Range", "bytes 2-5/10")
                    .setBody("2345"));
            server.enqueue(new MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "audio/mpeg")
                    .setHeader("Content-Length", "10"));
            server.start();

            MusicApi api = new MusicApi("https://127.0.0.1:" + server.getPort(), "tok");
            HttpsAudioRelay relay = new HttpsAudioRelay(api, "/track/stream?guid=1");
            try {
                HttpURLConnection get = (HttpURLConnection) new URL(relay.url()).openConnection();
                assertEquals(200, get.getResponseCode());
                assertEquals("audio/mpeg", get.getContentType());
                assertEquals("0123456789", readText(get.getInputStream()));
                get.disconnect();

                HttpURLConnection range = (HttpURLConnection) new URL(relay.url()).openConnection();
                range.setRequestProperty("Range", "bytes=2-5");
                assertEquals(206, range.getResponseCode());
                assertEquals("bytes 2-5/10", range.getHeaderField("Content-Range"));
                assertEquals("2345", readText(range.getInputStream()));
                range.disconnect();

                HttpURLConnection head = (HttpURLConnection) new URL(relay.url()).openConnection();
                head.setRequestMethod("HEAD");
                assertEquals(200, head.getResponseCode());
                assertEquals(10, head.getContentLength());
                head.disconnect();

                RecordedRequest first = server.takeRequest();
                assertEquals("music-token=tok", first.getHeader("Cookie"));
                assertEquals("identity", first.getHeader("Accept-Encoding"));
                RecordedRequest second = server.takeRequest();
                assertEquals("bytes=2-5", second.getHeader("Range"));
                RecordedRequest third = server.takeRequest();
                assertEquals("HEAD", third.getMethod());

                String oldUrl = relay.url();
                server.enqueue(new MockResponse().setResponseCode(200).setBody("track2"));
                String newUrl = relay.mount(api, "/track/stream?guid=2");

                HttpURLConnection stale = (HttpURLConnection) new URL(oldUrl).openConnection();
                assertEquals(404, stale.getResponseCode());
                stale.disconnect();

                HttpURLConnection secondTrack = (HttpURLConnection) new URL(newUrl).openConnection();
                assertEquals(200, secondTrack.getResponseCode());
                assertEquals("track2", readText(secondTrack.getInputStream()));
                secondTrack.disconnect();
            } finally {
                relay.close();
            }
        }
    }

    @Test
    public void updateManifestProvidesVersionAndDownloadUrl() throws Exception {
        AppUpdate.Release release = AppUpdate.parseRelease(
                "{\"version\":\"0.4.10\",\"apk\":\"fnmusic_0.4.10.apk\"}".getBytes(StandardCharsets.UTF_8));
        assertEquals("0.4.10", release.version);
        assertEquals("https://fnmusic.lzja.cc/downloads/fnmusic_0.4.10.apk", release.downloadUrl());
        assertTrue(new AppUpdate.Versions("0.4.9", release).newer);
        assertFalse(new AppUpdate.Versions("0.4.10", release).newer);
        assertFalse(new AppUpdate.Versions("0.4.11", release).newer);
    }

    @Test
    public void updateManifestRejectsInvalidFieldsAndPaths() {
        String[] invalid = {
                "<html>", "{}", "{\"version\":\"0.4\",\"apk\":\"fnmusic.apk\"}",
                "{\"version\":\"0.4.4\",\"apk\":\"../fnmusic.apk\"}",
                "{\"version\":\"0.4.4\",\"apk\":\"https://example.com/fnmusic.apk\"}",
                "{\"version\":\"0.4.4\",\"apk\":\"%2fother.apk\"}"
        };
        for (String json : invalid) {
            try {
                AppUpdate.parseRelease(json.getBytes(StandardCharsets.UTF_8));
                fail("Accepted invalid update manifest: " + json);
            } catch (AppUpdate.UpdateError expected) {
                assertEquals("更新清单格式不正确。", expected.getMessage());
            }
        }
    }

    @Test
    public void neteaseStreamResolvesThroughGatewayAndKeepsCredentialsOffCdn() throws Exception {
        TrustedCerts certs = new TrustedCerts(new TrustedCertsTest.MemoryStore());
        InputStream ca = new ByteArrayInputStream(CERT_B_PEM.getBytes(StandardCharsets.US_ASCII));
        HttpClients.initForTest(certs, Collections.singletonList(ca));

        try (MockWebServer server = new MockWebServer()) {
            server.useHttps(serverSocketFactory(CERT_B_PEM, KEY_B_PEM), false);
            server.start();
            String endpoint = "https://127.0.0.1:" + server.getPort();
            server.enqueue(new MockResponse().setBody("{\"url\":\"" + endpoint
                    + "/cdn/track.mp3\",\"format\":\"mp3\",\"bytes\":10}"));
            server.enqueue(new MockResponse().setResponseCode(206)
                    .setHeader("Content-Type", "audio/mpeg")
                    .setHeader("Content-Range", "bytes 2-5/10").setBody("2345"));

            NeteaseSource source = new NeteaseSource(endpoint + "/netease-api", "session");
            HttpsAudioRelay relay = new HttpsAudioRelay();
            try {
                String played = relay.mount(source, source.streamPath("42"));
                HttpURLConnection stream = (HttpURLConnection) new URL(played).openConnection();
                try {
                    stream.setRequestProperty("Range", "bytes=2-5");
                    assertEquals(206, stream.getResponseCode());
                    assertEquals("2345", readText(stream.getInputStream()));
                } finally {
                    stream.disconnect();
                }

                RecordedRequest resolve = server.takeRequest();
                assertEquals("/netease-api/v1/tracks/42/audio", resolve.getPath());
                assertEquals("Bearer session", resolve.getHeader("Authorization"));
                RecordedRequest cdn = server.takeRequest();
                assertEquals("/cdn/track.mp3", cdn.getPath());
                assertEquals("bytes=2-5", cdn.getHeader("Range"));
                assertEquals(null, cdn.getHeader("Authorization"));
                assertEquals(null, cdn.getHeader("Cookie"));
                assertEquals(10, MusicApi.audioSize(source.metadata("42")));
            } finally {
                relay.close();
            }
        }
    }

    private MusicApi nas(MockWebServer server) throws Exception {
        TrustedCerts certs = new TrustedCerts(new TrustedCertsTest.MemoryStore());
        HttpClients.initForTest(certs, Collections.singletonList(
                new ByteArrayInputStream(CERT_B_PEM.getBytes(StandardCharsets.US_ASCII))));
        server.useHttps(serverSocketFactory(CERT_B_PEM, KEY_B_PEM), false);
        server.start();
        return new MusicApi("https://127.0.0.1:" + server.getPort(), "tok");
    }

    private static HttpURLConnection stream(String url) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setReadTimeout(5000);
        return connection;
    }

    @Test public void firstPageAndProgressiveAudioReuseOneTlsConnectionAndCacheOneGet() throws Exception {
        File dir = Files.createTempDirectory("audio-copy").toFile();
        ExecutorService disk = Executors.newSingleThreadExecutor();
        CompletableFuture<String> saved = new CompletableFuture<>();
        try (MockWebServer server = new MockWebServer()) {
            MusicApi api = nas(server);
            server.enqueue(new MockResponse().setBody("{\"code\":0,\"data\":{\"list\":[]}}"));
            server.enqueue(new MockResponse().setBody("0123456789").setHeader("Content-Type", "audio/flac")
                    .setResponseCode(206).setHeader("Content-Range", "bytes 0-9/10")
                    .throttleBody(5, 600, TimeUnit.MILLISECONDS));
            assertTrue(api.tracks("", 1, false).tracks.isEmpty());
            HttpsAudioRelay relay = new HttpsAudioRelay();
            try {
                String url = relay.mount(api, api.streamPath("1"), length ->
                        new StreamCache(disk, dir, length, file -> saved.complete(
                                new String(Files.readAllBytes(file.toPath()), StandardCharsets.US_ASCII))));
                HttpURLConnection c = stream(url);
                c.setRequestProperty("Range", "bytes=0-");
                try (InputStream input = c.getInputStream()) {
                    assertEquals('0', input.read());
                    assertFalse(saved.isDone());
                    assertEquals("123456789", readText(input));
                }
                assertEquals("0123456789", saved.get(3, TimeUnit.SECONDS));
                assertEquals(2, server.getRequestCount());
                assertTrue(server.takeRequest().getPath().contains("/track/list?"));
                assertEquals(1, server.takeRequest().getSequenceNumber());
            } finally { relay.close(); }
        } finally {
            disk.shutdown();
            assertTrue(disk.awaitTermination(3, TimeUnit.SECONDS));
            assertTrue(dir.delete());
        }
    }

    @Test public void interruptedAudioResumesOnlyMatchingBytesAndStrongValidator() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            MusicApi api = nas(server);
            HttpsAudioRelay relay = new HttpsAudioRelay();
            try {
                for (String tag : new String[]{"\"v1\"", "\"changed\""}) {
                    server.enqueue(new MockResponse().setBody("0123456789").setHeader("ETag", "\"v1\"")
                            .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY));
                    server.enqueue(new MockResponse().setResponseCode(206).setBody("56789")
                            .setHeader("Content-Range", "bytes 5-9/10").setHeader("ETag", tag));
                    String value = readText(stream(relay.mount(api, api.streamPath("1"))).getInputStream());
                    assertEquals(tag.equals("\"v1\"") ? "0123456789" : "01234", value);
                    assertEquals(null, server.takeRequest().getHeader("Range"));
                    RecordedRequest retry = server.takeRequest(2, TimeUnit.SECONDS);
                    assertNotNull(retry);
                    assertEquals("bytes=5-9", retry.getHeader("Range"));
                    assertEquals("\"v1\"", retry.getHeader("If-Range"));
                }
            } finally { relay.close(); }
        }
    }

    @Test public void retryIsBoundedAndNeverReplaysUnauthorizedAudio() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            MusicApi api = nas(server);
            HttpsAudioRelay relay = new HttpsAudioRelay();
            try {
                server.enqueue(new MockResponse().setResponseCode(502));
                server.enqueue(new MockResponse().setResponseCode(503));
                server.enqueue(new MockResponse().setResponseCode(401));
                server.enqueue(new MockResponse().setBody("ok"));
                assertEquals(502, stream(relay.mount(api, api.streamPath("1"))).getResponseCode());
                assertEquals(2, server.getRequestCount());
                assertTrue(relay.error().contains("503"));
                assertEquals(502, stream(relay.mount(api, api.streamPath("2"))).getResponseCode());
                assertTrue(relay.error().contains("会话"));
                assertEquals(3, server.getRequestCount());
                assertEquals("ok", readText(stream(relay.mount(api, api.streamPath("3"))).getInputStream()));
                assertEquals("", relay.error());
            } finally { relay.close(); }
        }
    }

    @Test public void partialAudioNeverStartsCacheAndCacheFailureDoesNotBreakPlayback() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            MusicApi api = nas(server);
            HttpsAudioRelay relay = new HttpsAudioRelay();
            ExecutorService disk = Executors.newSingleThreadExecutor();
            File dir = Files.createTempDirectory("cache-full").toFile();
            java.util.concurrent.atomic.AtomicInteger writes = new java.util.concurrent.atomic.AtomicInteger();
            try {
                StreamCache.Factory factory = length -> {
                    writes.incrementAndGet();
                    return new StreamCache(disk, dir, length, file -> { throw new java.io.IOException("disk full"); });
                };
                server.enqueue(new MockResponse().setResponseCode(206).setHeader("Content-Type", "audio/mpeg")
                        .setHeader("Content-Range", "bytes 4-9/10").setBody("456789"));
                server.enqueue(new MockResponse().setHeader("Content-Type", "audio/mpeg").setBody("0123456789"));
                String url = relay.mount(api, api.streamPath("1"), factory);
                HttpURLConnection c = stream(url);
                c.setRequestProperty("Range", "bytes=4-");
                assertEquals("456789", readText(c.getInputStream()));
                assertEquals(0, writes.get());
                assertEquals("0123456789", readText(stream(url).getInputStream()));
                assertEquals(1, writes.get());
            } finally {
                relay.close();
                disk.shutdown();
                assertTrue(disk.awaitTermination(3, TimeUnit.SECONDS));
                assertTrue(dir.delete());
            }
        }
    }

    @Test public void switchingTracksCancelsOldStreamWithoutSavingOrRetryingIt() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            MusicApi api = nas(server);
            HttpsAudioRelay relay = new HttpsAudioRelay();
            ExecutorService disk = Executors.newSingleThreadExecutor();
            File dir = Files.createTempDirectory("cache-switch").toFile();
            CompletableFuture<Boolean> committed = new CompletableFuture<>();
            try {
                server.enqueue(new MockResponse().setHeader("Content-Type", "audio/mpeg")
                        .setHeader("ETag", "\"old\"").setBody("0123456789")
                        .throttleBody(5, 700, TimeUnit.MILLISECONDS));
                server.enqueue(new MockResponse().setBody("next"));
                String old = relay.mount(api, api.streamPath("1"), length ->
                        new StreamCache(disk, dir, length, file -> committed.complete(true)));
                try (InputStream input = stream(old).getInputStream()) {
                    assertEquals('0', input.read());
                    String next = relay.mount(api, api.streamPath("2"));
                    assertEquals("next", readText(stream(next).getInputStream()));
                    assertEquals(404, stream(old).getResponseCode());
                }
                assertEquals(2, server.getRequestCount());
                assertEquals("", relay.error());
            } finally {
                relay.close();
                disk.shutdown();
                assertTrue(disk.awaitTermination(3, TimeUnit.SECONDS));
                assertFalse(committed.isDone());
                assertTrue(dir.delete());
            }
        }
    }

    @Test public void unvalidatedBreakAndWrongSeekOffsetAreNeverSpliced() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            MusicApi api = nas(server);
            HttpsAudioRelay relay = new HttpsAudioRelay();
            try {
                server.enqueue(new MockResponse().setBody("0123456789").setHeader("ETag", "W/\"v1\"")
                        .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY));
                server.enqueue(new MockResponse().setResponseCode(206)
                        .setHeader("Content-Range", "bytes 1-3/10").setBody("123"));
                assertEquals("01234", readText(stream(relay.mount(api, api.streamPath("1"))).getInputStream()));
                assertEquals(1, server.getRequestCount());
                HttpURLConnection seek = stream(relay.mount(api, api.streamPath("2")));
                seek.setRequestProperty("Range", "bytes=4-6");
                assertEquals(502, seek.getResponseCode());
                assertEquals(2, server.getRequestCount());
            } finally { relay.close(); }
        }
    }

    @Test public void libraryRetriesOnlyTransientGetsAndPreservesExpiredSessionErrors() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            MusicApi api = nas(server);
            server.enqueue(new MockResponse().setResponseCode(502));
            server.enqueue(new MockResponse().setBody("{\"code\":0,\"data\":{\"list\":[{\"guid\":\"1\"}]}}"));
            server.enqueue(new MockResponse().setResponseCode(401));
            server.enqueue(new MockResponse().setResponseCode(503));
            server.enqueue(new MockResponse().setResponseCode(503).setHeader("Retry-After", "60"));
            assertEquals(1, api.tracks("", 1, false).tracks.size());
            assertEquals(2, server.getRequestCount());
            try {
                api.tracks("", 1, false);
                fail("Expired session accepted");
            } catch (MusicApi.ApiError expected) { assertTrue(expected.expired); }
            assertEquals(3, server.getRequestCount());
            try {
                api.favorite("1", true);
                fail("Failed mutation accepted");
            } catch (MusicApi.ApiError expected) { assertFalse(expected.expired); }
            assertEquals(4, server.getRequestCount());
            try {
                api.tracks("", 1, false);
                fail("Gateway error ignored");
            } catch (MusicApi.ApiError expected) { assertFalse(expected.expired); }
            assertEquals(5, server.getRequestCount());
        }
    }

    private static SSLSocketFactory serverSocketFactory(String certPem, String keyPem) throws Exception {
        X509Certificate cert = TrustedCertsTest.parseCert(certPem);
        String body = keyPem.replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s+", "");
        byte[] keyBytes = Base64.getDecoder().decode(body);
        PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(keyBytes));

        KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
        ks.load(null, null);
        ks.setKeyEntry("server", key, new char[0], new Certificate[]{cert});
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, new char[0]);

        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), null, null);
        return ctx.getSocketFactory();
    }

    private static String readText(InputStream in) throws Exception {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.US_ASCII))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) sb.append(line);
            return sb.toString();
        }
    }
}
