package com.fnmusic.car;

import static org.junit.Assert.assertArrayEquals;

import org.junit.Test;

public class Tls12Test {
    @Test
    public void selectsModernProtocolsSupportedBySocket() {
        assertArrayEquals(
                new String[]{"TLSv1.3", "TLSv1.2"},
                Tls12.selectProtocols(new String[]{"TLSv1", "TLSv1.1", "TLSv1.2", "TLSv1.3"}));

        assertArrayEquals(
                new String[]{"TLSv1.2"},
                Tls12.selectProtocols(new String[]{"SSLv3", "TLSv1", "TLSv1.1", "TLSv1.2"}));

        assertArrayEquals(
                new String[0],
                Tls12.selectProtocols(new String[]{"TLSv1", "TLSv1.1"}));

        assertArrayEquals(new String[0], Tls12.selectProtocols(null));
    }
}
