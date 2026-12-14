package com.jclinical.payments.infra.pey;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Map;

/** Renderiza el contenido qrString recibido de Pey sin enviar el QR externo a logs. */
final class PeyQrPng {
    private static final int SIZE = 360;
    private PeyQrPng() { }

    static byte[] render(String qrString) {
        if (qrString == null || qrString.isBlank() || qrString.length() > 4_000) return null;
        try {
            BitMatrix matrix = new MultiFormatWriter().encode(qrString, BarcodeFormat.QR_CODE, SIZE, SIZE,
                    Map.of(EncodeHintType.CHARACTER_SET, "UTF-8", EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M));
            BufferedImage image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++)
                image.setRGB(x, y, matrix.get(x, y) ? 0xff000000 : 0xffffffff);
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            if (!ImageIO.write(image, "PNG", output)) return null;
            byte[] png = output.toByteArray();
            return png.length <= HttpPeyClient.MAX_QR_IMAGE_BYTES ? png : null;
        } catch (Exception invalidQr) {
            return null;
        }
    }
}
