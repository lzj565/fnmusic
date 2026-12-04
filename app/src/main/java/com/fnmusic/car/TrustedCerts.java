package com.fnmusic.car;

import android.content.Context;
import android.content.SharedPreferences;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.cert.CertificateEncodingException;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Persists user-approved NAS leaf certificates pinned per host and captures rejected
 * certificates so the UI can display their SHA-256 fingerprint for confirmation.
 */
final class TrustedCerts {
    interface Store {
        Map<String, Set<String>> load();
        void save(Map<String, Set<String>> entries);
    }

    static final class Rejected {
        final String host;
        final X509Certificate certificate;
        final boolean hostnameMismatch;

        Rejected(String host, X509Certificate certificate, boolean hostnameMismatch) {
            this.host = host == null ? "" : host.toLowerCase(Locale.ROOT);
            this.certificate = certificate;
            this.hostnameMismatch = hostnameMismatch;
        }
    }

    static final class UntrustedCertificateException extends CertificateException {
        final X509Certificate certificate;

        UntrustedCertificateException(X509Certificate certificate, Throwable cause) {
            super("Server certificate is not trusted", cause);
            this.certificate = certificate;
        }
    }

    private final Store store;
    private final Map<String, Set<String>> pinned = new HashMap<>();
    private final ThreadLocal<Rejected> lastRejected = new ThreadLocal<>();

    TrustedCerts(Context context) {
        this(new PrefsStore(context.getSharedPreferences("trusted_certs", Context.MODE_PRIVATE)));
    }

    TrustedCerts(Store store) {
        this.store = store;
        reload();
    }

    synchronized void reload() {
        pinned.clear();
        for (Map.Entry<String, Set<String>> entry : store.load().entrySet()) {
            String host = normalizeHost(entry.getKey());
            if (host.isEmpty() || entry.getValue() == null || entry.getValue().isEmpty()) continue;
            Set<String> hashes = new LinkedHashSet<>();
            for (String hash : entry.getValue()) {
                String clean = normalizeHex(hash);
                if (!clean.isEmpty()) hashes.add(clean);
            }
            if (!hashes.isEmpty()) pinned.put(host, hashes);
        }
    }

    synchronized boolean isTrusted(String host, X509Certificate certificate) {
        if (certificate == null) return false;
        String hash = sha256Hex(certificate);
        if (hash.isEmpty()) return false;
        String key = normalizeHost(host);
        if (!key.isEmpty()) {
            Set<String> hashes = pinned.get(key);
            return hashes != null && hashes.contains(hash);
        }
        // When invoked before HostnameVerifier provides the target host, allow only if
        // the exact leaf certificate fingerprint is pinned; HostnameVerifier enforces host binding.
        for (Set<String> hashes : pinned.values()) {
            if (hashes.contains(hash)) return true;
        }
        return false;
    }

    synchronized void trust(String host, X509Certificate certificate) {
        String key = normalizeHost(host);
        String hash = sha256Hex(certificate);
        if (key.isEmpty() || hash.isEmpty()) return;
        Set<String> hashes = pinned.get(key);
        if (hashes == null) {
            hashes = new LinkedHashSet<>();
            pinned.put(key, hashes);
        }
        hashes.add(hash);
        store.save(copyPinned());
    }

    synchronized int count() {
        int total = 0;
        for (Set<String> hashes : pinned.values()) total += hashes.size();
        return total;
    }

    synchronized List<String> summaries() {
        List<String> rows = new ArrayList<>();
        List<String> hosts = new ArrayList<>(pinned.keySet());
        Collections.sort(hosts);
        for (String host : hosts) {
            Set<String> hashes = pinned.get(host);
            if (hashes == null) continue;
            for (String hash : hashes) {
                rows.add(host + "\nSHA-256: " + formatFingerprint(hash));
            }
        }
        return rows;
    }

    synchronized void clearAll() {
        pinned.clear();
        store.save(Collections.emptyMap());
    }

    void clearRejected() {
        lastRejected.remove();
    }

    void recordRejected(String host, X509Certificate certificate, boolean hostnameMismatch) {
        if (certificate != null) lastRejected.set(new Rejected(host, certificate, hostnameMismatch));
    }

    Rejected consumeRejected() {
        Rejected value = lastRejected.get();
        lastRejected.remove();
        return value;
    }

    static String normalizeHost(String host) {
        return host == null ? "" : host.trim().toLowerCase(Locale.ROOT);
    }

    static String sha256Hex(X509Certificate certificate) {
        if (certificate == null) return "";
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded());
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b & 255) >>> 4, 16))
                        .append(Character.forDigit(b & 15, 16));
            }
            return hex.toString();
        } catch (CertificateEncodingException | NoSuchAlgorithmException e) {
            return "";
        }
    }

    static String formatFingerprint(String hex) {
        String clean = normalizeHex(hex).toUpperCase(Locale.ROOT);
        StringBuilder formatted = new StringBuilder(clean.length() + clean.length() / 2);
        for (int i = 0; i < clean.length(); i += 2) {
            if (i > 0) formatted.append(':');
            formatted.append(clean, i, Math.min(i + 2, clean.length()));
        }
        return formatted.toString();
    }

    static String describe(String host, X509Certificate cert) {
        SimpleDateFormat dates = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        Date from = cert.getNotBefore();
        Date until = cert.getNotAfter();
        return "服务器: " + (host == null || host.isEmpty() ? "未知" : host) +
                "\n主体: " + cert.getSubjectX500Principal().getName() +
                "\n签发者: " + cert.getIssuerX500Principal().getName() +
                "\n有效期: " + dates.format(from) + " ~ " + dates.format(until) +
                "\nSHA-256 指纹:\n" + formatFingerprint(sha256Hex(cert));
    }

    private Map<String, Set<String>> copyPinned() {
        Map<String, Set<String>> copy = new HashMap<>();
        for (Map.Entry<String, Set<String>> entry : pinned.entrySet()) {
            copy.put(entry.getKey(), new LinkedHashSet<>(entry.getValue()));
        }
        return copy;
    }

    private static String normalizeHex(String value) {
        if (value == null) return "";
        String clean = value.replace(":", "").trim().toLowerCase(Locale.ROOT);
        return clean.matches("[0-9a-f]{64}") ? clean : "";
    }

    private static final class PrefsStore implements Store {
        private final SharedPreferences prefs;

        PrefsStore(SharedPreferences prefs) { this.prefs = prefs; }

        @Override public Map<String, Set<String>> load() {
            Map<String, Set<String>> result = new HashMap<>();
            for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
                if (entry.getValue() instanceof Set<?>) {
                    Set<String> hashes = new LinkedHashSet<>();
                    for (Object item : (Set<?>) entry.getValue()) {
                        if (item instanceof String) hashes.add((String) item);
                    }
                    result.put(entry.getKey(), hashes);
                } else if (entry.getValue() instanceof String) {
                    result.put(entry.getKey(), new LinkedHashSet<>(
                            Collections.singletonList((String) entry.getValue())));
                }
            }
            return result;
        }

        @Override public void save(Map<String, Set<String>> entries) {
            SharedPreferences.Editor editor = prefs.edit().clear();
            for (Map.Entry<String, Set<String>> entry : entries.entrySet()) {
                editor.putStringSet(entry.getKey(), new LinkedHashSet<>(entry.getValue()));
            }
            editor.apply();
        }
    }
}
