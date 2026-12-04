package com.fnmusic.car;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Wraps an {@link SSLSocketFactory} to ensure modern TLS protocols (TLS 1.3 and TLS 1.2)
 * are explicitly enabled on newly created sockets, notably on Android 4.x (API < 20).
 */
final class Tls12 extends SSLSocketFactory {
    private static final String[] PREFERRED_PROTOCOLS = {"TLSv1.3", "TLSv1.2"};
    private static Tls12 instance;
    private final SSLSocketFactory delegate;

    static synchronized Tls12 shared() throws Exception {
        if (instance == null) instance = new Tls12();
        return instance;
    }

    Tls12() throws Exception {
        SSLContext context = SSLContext.getInstance("TLSv1.2");
        context.init(null, null, null);
        delegate = context.getSocketFactory();
    }

    Tls12(SSLSocketFactory delegate) {
        this.delegate = delegate;
    }

    static String[] selectProtocols(String[] supported) {
        if (supported == null || supported.length == 0) return new String[0];
        Set<String> available = new HashSet<>(Arrays.asList(supported));
        List<String> chosen = new ArrayList<>(PREFERRED_PROTOCOLS.length);
        for (String protocol : PREFERRED_PROTOCOLS) {
            if (available.contains(protocol)) chosen.add(protocol);
        }
        return chosen.toArray(new String[0]);
    }

    private Socket enable(Socket socket) {
        if (socket instanceof SSLSocket) {
            SSLSocket ssl = (SSLSocket) socket;
            String[] enabled = selectProtocols(ssl.getSupportedProtocols());
            if (enabled.length > 0) ssl.setEnabledProtocols(enabled);
        }
        return socket;
    }

    @Override public String[] getDefaultCipherSuites() { return delegate.getDefaultCipherSuites(); }
    @Override public String[] getSupportedCipherSuites() { return delegate.getSupportedCipherSuites(); }
    @Override public Socket createSocket() throws IOException { return enable(delegate.createSocket()); }
    @Override public Socket createSocket(Socket socket, String host, int port, boolean close) throws IOException {
        return enable(delegate.createSocket(socket, host, port, close));
    }
    @Override public Socket createSocket(String host, int port) throws IOException {
        return enable(delegate.createSocket(host, port));
    }
    @Override public Socket createSocket(String host, int port, InetAddress local, int localPort) throws IOException {
        return enable(delegate.createSocket(host, port, local, localPort));
    }
    @Override public Socket createSocket(InetAddress host, int port) throws IOException {
        return enable(delegate.createSocket(host, port));
    }
    @Override public Socket createSocket(InetAddress host, int port, InetAddress local, int localPort) throws IOException {
        return enable(delegate.createSocket(host, port, local, localPort));
    }
}
