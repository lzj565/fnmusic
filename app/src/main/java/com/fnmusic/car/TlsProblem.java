package com.fnmusic.car;

import java.net.URI;
import java.security.cert.CertificateException;
import java.security.cert.CertificateExpiredException;
import java.security.cert.CertificateNotYetValidException;
import java.security.cert.X509Certificate;
import java.util.Locale;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLPeerUnverifiedException;

final class TlsProblem {
    static boolean isTls(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SSLException || cause instanceof CertificateException) return true;
        }
        return false;
    }

    static HttpClients.UntrustedTlsException findUntrusted(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpClients.UntrustedTlsException) {
                return (HttpClients.UntrustedTlsException) cause;
            }
        }
        return null;
    }

    static boolean canOfferTrust(Throwable error) {
        HttpClients.UntrustedTlsException untrusted = findUntrusted(error);
        if (untrusted == null || untrusted.certificate == null) return false;
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof CertificateExpiredException
                    || cause instanceof CertificateNotYetValidException) {
                return false;
            }
        }
        return true;
    }

    static String reason(Throwable error) {
        HttpClients.UntrustedTlsException untrustedDetails = findUntrusted(error);
        boolean expired = false;
        boolean hostname = untrustedDetails != null && untrustedDetails.hostnameMismatch;
        boolean untrusted = untrustedDetails != null && !untrustedDetails.hostnameMismatch;
        boolean protocol = false;
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpClients.UntrustedTlsException) continue;
            String message = String.valueOf(cause.getMessage()).toLowerCase(Locale.ROOT);
            expired |= cause instanceof CertificateExpiredException ||
                    cause instanceof CertificateNotYetValidException ||
                    message.contains("certificate expired") || message.contains("not yet valid");
            hostname |= message.contains("hostname") || message.contains("doesn't match") ||
                    message.contains("subject alternative");
            untrusted |= cause instanceof CertificateException || message.contains("trust anchor") ||
                    message.contains("certification path") || message.contains("certificate_verify_failed") ||
                    message.contains("chain validation failed") ||
                    message.contains("unable to get local issuer");
            protocol |= message.contains("protocol version") || message.contains("cipher") ||
                    message.contains("handshake failure") || message.contains("handshake_failure") ||
                    message.contains("tlsv1 alert") || message.contains("sslv3 alert");
        }
        if (expired) return "证书已过期或尚未生效，请检查车机时间";
        if (hostname || error instanceof SSLPeerUnverifiedException && !untrusted)
            return "NAS 地址与证书域名不匹配，或服务器身份无法验证";
        if (untrusted) return "车机不信任 NAS 证书链";
        if (protocol) return "TLS 协议或加密套件可能不兼容";
        return "HTTPS 握手失败";
    }

    static String describe(Throwable error, String address) {
        String server = "未知";
        try {
            URI endpoint = URI.create(address.trim());
            if (endpoint.getHost() != null) {
                server = endpoint.getHost() + (endpoint.getPort() < 0 ? "" : ":" + endpoint.getPort());
            }
        } catch (IllegalArgumentException ignored) {
            // Avoid including unparsed input, which might contain credentials.
        }
        String provider;
        try {
            provider = HttpClients.get().tlsProvider();
        } catch (IllegalStateException ignored) {
            provider = "未初始化";
        }
        StringBuilder report = new StringBuilder(reason(error))
                .append("\n服务器 ").append(server)
                .append("\nTLS 引擎 ").append(provider)
                .append("\nAndroid ").append(android.os.Build.VERSION.RELEASE)
                .append(" · API ").append(android.os.Build.VERSION.SDK_INT);
        HttpClients.UntrustedTlsException untrusted = findUntrusted(error);
        if (untrusted != null && untrusted.certificate != null) {
            X509Certificate cert = untrusted.certificate;
            report.append("\n\n").append(TrustedCerts.describe(untrusted.host, cert));
        }
        int depth = 0;
        for (Throwable cause = error; cause != null && depth < 5; cause = cause.getCause(), depth++) {
            report.append("\n").append(cause.getClass().getSimpleName());
        }
        return report.toString();
    }

    private TlsProblem() {}
}
