import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;

/**
 * Draws the application glyph and writes it as a Windows icon.
 *
 * The mark is the one the tray uses — a rounded blue tile with a small hub and
 * two nodes — drawn again here rather than loaded from a file so the icon, the
 * tray and the window share a single definition instead of three copies of an
 * image that can drift apart.
 *
 * Windows wants an .ico, which is a directory of images; the PNG payloads are
 * written directly, which every version since Vista accepts and which keeps the
 * alpha channel intact at every size.
 *
 * Usage: java MakeIcon.java <output.ico>
 */
public final class MakeIcon {

    private static final int[] SIZES = {16, 24, 32, 48, 64, 128, 256};

    public static void main(String[] args) throws Exception {
        File out = new File(args.length > 0 ? args[0] : "icon.ico");
        List<byte[]> pngs = new ArrayList<>();
        for (int size : SIZES) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            ImageIO.write(draw(size), "png", buffer);
            pngs.add(buffer.toByteArray());
        }
        File parent = out.getAbsoluteFile().getParentFile();
        if (parent != null) parent.mkdirs();
        try (OutputStream raw = new FileOutputStream(out);
             DataOutputStream stream = new DataOutputStream(raw)) {
            writeLe16(stream, 0);              // reserved
            writeLe16(stream, 1);              // 1 = icon
            writeLe16(stream, SIZES.length);
            int offset = 6 + 16 * SIZES.length;
            for (int i = 0; i < SIZES.length; i++) {
                int size = SIZES[i];
                stream.writeByte(size >= 256 ? 0 : size);   // 0 means 256
                stream.writeByte(size >= 256 ? 0 : size);
                stream.writeByte(0);                        // palette size
                stream.writeByte(0);                        // reserved
                writeLe16(stream, 1);                       // colour planes
                writeLe16(stream, 32);                      // bits per pixel
                writeLe32(stream, pngs.get(i).length);
                writeLe32(stream, offset);
                offset += pngs.get(i).length;
            }
            for (byte[] png : pngs) stream.write(png);
        }
        System.out.println("wrote " + out.getAbsolutePath() + " (" + out.length() + " bytes)");
    }

    private static void writeLe16(DataOutputStream stream, int value) throws Exception {
        stream.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort((short) value).array());
    }

    private static void writeLe32(DataOutputStream stream, int value) throws Exception {
        stream.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array());
    }

    /** The glyph at one size, transparent outside the rounded tile. */
    private static BufferedImage draw(int size) {
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        float inset = Math.max(0.5f, size * 0.02f);
        g.setColor(new Color(0x2563EB));
        g.fill(new RoundRectangle2D.Float(inset, inset, size - inset * 2, size - inset * 2,
                size * 0.28f, size * 0.28f));
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(size * 0.075f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        float cx = size * 0.42f;
        float cy = size * 0.5f;
        float r = size * 0.10f;
        g.drawOval(Math.round(cx - r), Math.round(cy - r), Math.round(r * 2), Math.round(r * 2));
        g.drawLine(Math.round(cx + r), Math.round(cy), Math.round(size * 0.72f), Math.round(size * 0.33f));
        g.drawLine(Math.round(cx + r), Math.round(cy), Math.round(size * 0.72f), Math.round(size * 0.67f));
        g.fillOval(Math.round(size * 0.68f), Math.round(size * 0.26f),
                Math.round(size * 0.14f), Math.round(size * 0.14f));
        g.fillOval(Math.round(size * 0.68f), Math.round(size * 0.60f),
                Math.round(size * 0.14f), Math.round(size * 0.14f));
        g.dispose();
        return image;
    }
}
