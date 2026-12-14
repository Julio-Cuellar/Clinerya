package com.jclinical.payments.infra.pey;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class PeyQrPngTest {
    @Test
    void rendersTheQrPayloadAsPng() {
        byte[] png = PeyQrPng.render("{\"IDC\":\"fake-charge\"}");
        assertNotNull(png);
        assertArrayEquals(new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0d, 0x0a, 0x1a, 0x0a},
                java.util.Arrays.copyOf(png, 8));
    }
}
