package utils.images;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/// Converts between PNG and the device-independent bitmap Windows keeps on its clipboard.
public final class BitmapUtility {
    private static final int FILE_HEADER = 14;
    private static final int INFO_HEADER = 40;
    private static final int BITFIELDS = 3;

    private BitmapUtility() {
    }

    /// Returns null when the bitmap is in a form Java cannot read.
    public static byte[] toPNG(byte[] bitmap) throws IOException {
        if (bitmap.length < INFO_HEADER) return null;
        ByteBuffer info = ByteBuffer.wrap(bitmap).order(ByteOrder.LITTLE_ENDIAN);
        int header = info.getInt(0);
        int depth = Short.toUnsignedInt(info.getShort(14));
        int masks = header == INFO_HEADER && info.getInt(16) == BITFIELDS ? 12 : 0;
        int colors = info.getInt(32) != 0 ? info.getInt(32) : depth <= 8 ? 1 << depth : 0;
        ByteBuffer file = ByteBuffer.allocate(FILE_HEADER + bitmap.length).order(ByteOrder.LITTLE_ENDIAN);
        file.put((byte) 'B').put((byte) 'M').putInt(file.capacity()).putInt(0)
                .putInt(FILE_HEADER + header + masks + colors * 4).put(bitmap);
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(file.array()));
        if (image == null) return null;
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(image, "png", png);
        return png.toByteArray();
    }

    /// Flattens onto white, because the plain bitmap form has no transparency.
    public static byte[] fromPNG(byte[] png) throws IOException {
        BufferedImage source = ImageIO.read(new ByteArrayInputStream(png));
        if (source == null) return null;
        int width = source.getWidth();
        int height = source.getHeight();
        BufferedImage flat = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D canvas = flat.createGraphics();
        canvas.drawImage(source, 0, 0, Color.WHITE, null);
        canvas.dispose();
        int stride = (width * 3 + 3) & ~3;
        ByteBuffer out = ByteBuffer.allocate(INFO_HEADER + stride * height).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(INFO_HEADER).putInt(width).putInt(height).putShort((short) 1).putShort((short) 24)
                .putInt(0).putInt(stride * height).putInt(0).putInt(0).putInt(0).putInt(0);
        int[] row = new int[width];
        for (int y = 0; y < height; y++) {
            flat.getRGB(0, height - 1 - y, width, 1, row, 0, width);
            out.position(INFO_HEADER + y * stride);
            for (int pixel : row) out.put((byte) pixel).put((byte) (pixel >> 8)).put((byte) (pixel >> 16));
        }
        return out.array();
    }
}
