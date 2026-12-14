package com.fnmusic.car;

import android.content.Context;
import java.io.IOException;
import java.io.InputStream;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.Provider;
import java.security.Security;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateExpiredException;
import java.security.cert.CertificateFactory;
import java.security.cert.CertificateNotYetValidException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import okhttp3.ConnectionPool;
import okhttp3.ConnectionSpec;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.internal.tls.OkHostnameVerifier;
import org.conscrypt.Conscrypt;

/**
 * Provides shared OkHttp 3.12.x clients backed by Conscrypt (when available on Android)
 * and a composite TrustManager combining system CAs, bundled root CAs (ISRG Root X1/X2),
 * and user-confirmed host-pinned certificates.
 */
final class HttpClients {
    static final class UntrustedTlsException extends SSLException {
        final String host;
        final X509Certificate certificate;
        final boolean hostnameMismatch;

        UntrustedTlsException(String host, X509Certificate certificate,
                boolean hostnameMismatch, Throwable cause) {
            super(hostnameMismatch ? "Hostname verification failed" : "Untrusted server certificate", cause);
            this.host = host;
            this.certificate = certificate;
            this.hostnameMismatch = hostnameMismatch;
        }
    }

    private static final Object INIT_LOCK = new Object();
    private static volatile HttpClients instance;
    private static volatile TrustedCerts sharedTrustedCerts;
    private static volatile Context appContext;
    private static boolean prewarming;

    private final TrustedCerts trustedCerts;
    private final String tlsProvider;
    private final OkHttpClient apiClient;
    private final OkHttpClient coverClient;
    private final OkHttpClient mediaClient;
    private final OkHttpClient updateClient;
    private final ThreadLocal<String> activeHost = new ThreadLocal<>();

    /**
     * Loads user-pinned certificates synchronously (fast SharedPreferences read) and
     * warms up Conscrypt + system CA stores on a background thread to keep cold start fast.
     */
    static void prewarm(Context context) {
        Context app = context.getApplicationContext();
        appContext = app;
        ensureTrustedCerts(app);
        if (instance != null) return;
        synchronized (INIT_LOCK) {
            if (instance != null || prewarming) return;
            prewarming = true;
        }
        Thread worker = new Thread(() -> init(app), "FnMusic TLS init");
        worker.setDaemon(true);
        worker.start();
    }

    static TrustedCerts getTrustedCerts(Context context) {
        if (instance != null) return instance.trustedCerts;
        return ensureTrustedCerts(context.getApplicationContext());
    }

    private static synchronized TrustedCerts ensureTrustedCerts(Context app) {
        if (sharedTrustedCerts == null) sharedTrustedCerts = new TrustedCerts(app);
        return sharedTrustedCerts;
    }

    static void init(Context context) {
        Context app = context.getApplicationContext();
        appContext = app;
        if (instance != null) return;
        synchronized (INIT_LOCK) {
            if (instance != null) return;
            TrustedCerts certs = ensureTrustedCerts(app);
            List<InputStream> roots = new ArrayList<>();
            try {
                roots.add(app.getResources().openRawResource(R.raw.isrgrootx1));
                roots.add(app.getResources().openRawResource(R.raw.isrgrootx2));
                instance = create(certs, roots);
            } finally {
                prewarming = false;
                for (InputStream stream : roots) {
                    try { stream.close(); } catch (IOException ignored) {}
                }
            }
        }
    }

    static HttpClients get() {
        HttpClients current = instance;
        if (current != null) return current;
        Context app = appContext;
        if (app != null) {
            init(app);
            return instance;
        }
        throw new IllegalStateException("HttpClients.init(context) must be called first");
    }

    static synchronized void initForTest(TrustedCerts certs, List<InputStream> extraCaStreams) {
        sharedTrustedCerts = certs;
        instance = create(certs, extraCaStreams);
    }

    static HttpClients create(TrustedCerts certs, List<InputStream> extraCaStreams) {
        try {
            X509TrustManager systemTrustManager = defaultTrustManager();
            Provider conscryptProvider = installConscrypt();
            String providerName = conscryptProvider != null ? conscryptProvider.getName() : "系统默认";
            X509TrustManager bundledTrustManager = buildBundledTrustManager(extraCaStreams);
            return new HttpClients(certs, providerName, conscryptProvider,
                    systemTrustManager, bundledTrustManager);
        } catch (GeneralSecurityException | IOException e) {
            throw new IllegalStateException("Failed to initialize TLS stack", e);
        }
    }

    private HttpClients(TrustedCerts certs, String providerName, Provider conscryptProvider,
            X509TrustManager systemTrustManager, X509TrustManager bundledTrustManager)
            throws GeneralSecurityException {
        this.trustedCerts = certs;
        this.tlsProvider = providerName;

        CompositeTrustManager compositeTrust = new CompositeTrustManager(
                systemTrustManager, bundledTrustManager, certs, activeHost);
        SSLContext sslContext = conscryptProvider != null
                ? SSLContext.getInstance("TLS", conscryptProvider)
                : SSLContext.getInstance("TLS");
        sslContext.init(null, new TrustManager[]{compositeTrust}, null);
        SSLSocketFactory socketFactory = new Tls12(sslContext.getSocketFactory());
        HostnameVerifier verifier = new PinningHostnameVerifier(certs);

        ConnectionPool pool = new ConnectionPool(6, 5, TimeUnit.MINUTES);
        List<ConnectionSpec> specs = Arrays.asList(ConnectionSpec.MODERN_TLS, ConnectionSpec.CLEARTEXT);

        this.apiClient = new OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .connectionPool(pool)
                .eventListenerFactory(call -> {
                    String path = call.request().url().encodedPath();
                    if (path.endsWith("/track/stream")) return new NasNetwork("audio");
                    if (path.endsWith("/track/list") || path.endsWith("/user/password-login")
                            || path.endsWith("/api/v1/fn/con")) return new NasNetwork("session");
                    return okhttp3.EventListener.NONE;
                })
                .connectionSpecs(specs)
                .sslSocketFactory(socketFactory, compositeTrust)
                .hostnameVerifier(verifier)
                .addInterceptor(new TlsTrackingInterceptor())
                .build();

        this.coverClient = this.apiClient.newBuilder()
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(4, TimeUnit.SECONDS)
                .build();

        this.mediaClient = this.apiClient.newBuilder()
                .readTimeout(12, TimeUnit.SECONDS)
                .build();

        this.updateClient = this.apiClient.newBuilder()
                .readTimeout(30, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(false)
                .addNetworkInterceptor(chain -> {
                    Request request = chain.request();
                    if (!request.isHttps()) {
                        throw new IOException("Refusing non-HTTPS update request");
                    }
                    return chain.proceed(request);
                })
                .build();
    }

    OkHttpClient apiClient() { return apiClient; }

    OkHttpClient mediaClient(int readTimeoutMs) {
        if (readTimeoutMs == 4000) return coverClient;
        if (readTimeoutMs == 12000) return mediaClient;
        return apiClient.newBuilder()
                .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
                .build();
    }

    OkHttpClient updateClient() { return updateClient; }

    TrustedCerts trustedCerts() { return trustedCerts; }

    String tlsProvider() { return tlsProvider; }

    private static Provider installConscrypt() {
        try {
            if (!Conscrypt.isAvailable()) return null;
            Provider provider = Conscrypt.newProvider();
            Security.insertProviderAt(provider, 1);
            return provider;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static X509TrustManager defaultTrustManager() throws GeneralSecurityException {
        TrustManagerFactory factory = TrustManagerFactory.getInstance(
                TrustManagerFactory.getDefaultAlgorithm());
        factory.init((KeyStore) null);
        return firstX509TrustManager(factory.getTrustManagers());
    }

    private static X509TrustManager buildBundledTrustManager(List<InputStream> streams)
            throws GeneralSecurityException, IOException {
        if (streams == null || streams.isEmpty()) return null;
        CertificateFactory certFactory = CertificateFactory.getInstance("X.509");
        KeyStore keyStore = KeyStore.getInstance(KeyStore.getDefaultType());
        keyStore.load(null, null);
        int index = 0;
        for (InputStream stream : streams) {
            if (stream == null) continue;
            for (Certificate cert : certFactory.generateCertificates(stream)) {
                keyStore.setCertificateEntry("bundled_" + (index++), cert);
            }
        }
        if (index == 0) return null;
        TrustManagerFactory factory = TrustManagerFactory.getInstance(
                TrustManagerFactory.getDefaultAlgorithm());
        factory.init(keyStore);
        return firstX509TrustManager(factory.getTrustManagers());
    }

    private static X509TrustManager firstX509TrustManager(TrustManager[] managers) {
        for (TrustManager manager : managers) {
            if (manager instanceof X509TrustManager) return (X509TrustManager) manager;
        }
        throw new IllegalStateException("No X509TrustManager found");
    }

    private static boolean isDateError(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof CertificateExpiredException
                    || cause instanceof CertificateNotYetValidException) {
                return true;
            }
        }
        return false;
    }

    private static TrustedCerts.UntrustedCertificateException findUntrusted(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof TrustedCerts.UntrustedCertificateException) {
                return (TrustedCerts.UntrustedCertificateException) cause;
            }
        }
        return null;
    }

    private final class TlsTrackingInterceptor implements Interceptor {
        @Override public Response intercept(Chain chain) throws IOException {
            Request request = chain.request();
            activeHost.set(request.url().host());
            trustedCerts.clearRejected();
            try {
                return chain.proceed(request);
            } catch (IOException error) {
                if (error instanceof SSLException) {
                    TrustedCerts.Rejected rejected = trustedCerts.consumeRejected();
                    if (rejected != null) {
                        throw new UntrustedTlsException(rejected.host.isEmpty()
                                ? request.url().host() : rejected.host,
                                rejected.certificate, rejected.hostnameMismatch, error);
                    }
                    TrustedCerts.UntrustedCertificateException untrusted = findUntrusted(error);
                    if (untrusted != null) {
                        throw new UntrustedTlsException(request.url().host(),
                                untrusted.certificate, false, error);
                    }
                }
                throw error;
            } finally {
                trustedCerts.clearRejected();
                activeHost.remove();
            }
        }
    }

    private static final class CompositeTrustManager implements X509TrustManager {
        private final X509TrustManager systemManager;
        private final X509TrustManager bundledManager;
        private final TrustedCerts trustedCerts;
        private final ThreadLocal<String> activeHost;

        CompositeTrustManager(X509TrustManager systemManager, X509TrustManager bundledManager,
                TrustedCerts trustedCerts, ThreadLocal<String> activeHost) {
            this.systemManager = systemManager;
            this.bundledManager = bundledManager;
            this.trustedCerts = trustedCerts;
            this.activeHost = activeHost;
        }

        @Override public void checkClientTrusted(X509Certificate[] chain, String authType)
                throws CertificateException {
            systemManager.checkClientTrusted(chain, authType);
        }

        @Override public void checkServerTrusted(X509Certificate[] chain, String authType)
                throws CertificateException {
            CertificateException lastError;
            try {
                systemManager.checkServerTrusted(chain, authType);
                return;
            } catch (CertificateException e) {
                lastError = e;
            }

            if (bundledManager != null) {
                try {
                    bundledManager.checkServerTrusted(chain, authType);
                    return;
                } catch (CertificateException e) {
                    lastError = e;
                }
            }

            if (isDateError(lastError)) throw lastError;

            if (chain != null && chain.length > 0) {
                X509Certificate leaf = chain[0];
                leaf.checkValidity();
                String host = activeHost.get();
                if (trustedCerts.isTrusted(host, leaf)) return;
                trustedCerts.recordRejected(host, leaf, false);
                throw new TrustedCerts.UntrustedCertificateException(leaf, lastError);
            }
            throw lastError;
        }

        @Override public X509Certificate[] getAcceptedIssuers() {
            List<X509Certificate> issuers = new ArrayList<>();
            Collections.addAll(issuers, systemManager.getAcceptedIssuers());
            if (bundledManager != null) Collections.addAll(issuers, bundledManager.getAcceptedIssuers());
            return issuers.toArray(new X509Certificate[0]);
        }
    }

    private static final class PinningHostnameVerifier implements HostnameVerifier {
        private final TrustedCerts trustedCerts;

        PinningHostnameVerifier(TrustedCerts trustedCerts) {
            this.trustedCerts = trustedCerts;
        }

        @Override public boolean verify(String hostname, SSLSession session) {
            if (OkHostnameVerifier.INSTANCE.verify(hostname, session)) return true;
            try {
                Certificate[] peers = session.getPeerCertificates();
                if (peers != null && peers.length > 0 && peers[0] instanceof X509Certificate) {
                    X509Certificate leaf = (X509Certificate) peers[0];
                    if (trustedCerts.isTrusted(hostname, leaf)) return true;
                    trustedCerts.recordRejected(hostname, leaf, true);
                }
            } catch (SSLPeerUnverifiedException ignored) {
                // No peer certificate available to inspect.
            }
            return false;
        }
    }
}
