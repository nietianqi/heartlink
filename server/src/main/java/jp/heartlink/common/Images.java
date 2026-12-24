package jp.heartlink.common;

import com.google.zxing.*;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.multi.qrcode.QRCodeMultiReader;
import net.coobird.thumbnailator.Thumbnails;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Map;
import java.util.Random;

/** 图片处理：重新编码（顺带去掉定位等元数据）、缩放、模糊、感知哈希、二维码检测、不可见水印。 */
public final class Images {
    public static final long MAX_PIXELS = 50_000_000;

    /** 解码并按 EXIF 方向摆正；输出不带任何元数据。 */
    public static BufferedImage decode(byte[] b) {
        try {
            try (var iis = ImageIO.createImageInputStream(new ByteArrayInputStream(b))) {
                var readers = ImageIO.getImageReaders(iis);
                if (!readers.hasNext()) throw ApiException.bad("请上传 JPG 或 PNG 图片");
                var rd = readers.next();
                rd.setInput(iis);
                if ((long) rd.getWidth(0) * rd.getHeight(0) > MAX_PIXELS) throw ApiException.bad("图片尺寸太大，请换一张");
                rd.dispose();
            }
            BufferedImage im = Thumbnails.of(new ByteArrayInputStream(b)).scale(1).useExifOrientation(true).asBufferedImage();
            BufferedImage rgb = new BufferedImage(im.getWidth(), im.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = rgb.createGraphics();
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, im.getWidth(), im.getHeight());
            g.drawImage(im, 0, 0, null);
            g.dispose();
            return rgb;
        } catch (IOException e) { throw ApiException.bad("图片无法读取，请换一张"); }
    }

    public static BufferedImage fit(BufferedImage im, int maxW, int maxH) {
        if (im.getWidth() <= maxW && im.getHeight() <= maxH) return im;
        try { return Thumbnails.of(im).size(maxW, maxH).asBufferedImage(); } catch (IOException e) { throw new IllegalStateException(e); }
    }

    public static BufferedImage square(BufferedImage im, int size) {
        int s = Math.min(im.getWidth(), im.getHeight());
        // 人像取偏上的位置，避免裁掉头部
        BufferedImage crop = im.getSubimage((im.getWidth() - s) / 2, (im.getHeight() - s) / 4, s, s);
        return scaleTo(crop, size, size);
    }

    static BufferedImage scaleTo(BufferedImage im, int w, int h) {
        try { return Thumbnails.of(im).forceSize(w, h).asBufferedImage(); } catch (IOException e) { throw new IllegalStateException(e); }
    }

    /** 真正丢掉细节的模糊图：先缩到十几个像素再放大，前端拿不到原图。 */
    public static BufferedImage blur(BufferedImage im) {
        return scaleTo(scaleTo(square(im, 96), 9, 9), 180, 180);
    }

    public static byte[] jpeg(BufferedImage im, double q) {
        try {
            var out = new ByteArrayOutputStream();
            Thumbnails.of(im).scale(1).outputFormat("jpg").outputQuality(q).toOutputStream(out);
            return out.toByteArray();
        } catch (IOException e) { throw new IllegalStateException(e); }
    }

    private static int lum(int rgb) { return ((rgb >> 16 & 255) * 299 + (rgb >> 8 & 255) * 587 + (rgb & 255) * 114) / 1000; }

    /** dHash：用于发现同一张照片被多个账号使用。 */
    public static String phash(BufferedImage im) {
        BufferedImage s = scaleTo(im, 9, 8);
        long h = 0;
        for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++) h = h << 1 | (lum(s.getRGB(x, y)) > lum(s.getRGB(x + 1, y)) ? 1 : 0);
        return String.format("%016x", h);
    }

    /** 生成二维码：每行一个字符串，1 为黑格。用于后台绑定验证器。 */
    public static java.util.List<String> qr(String text) {
        try {
            var m = com.google.zxing.qrcode.encoder.Encoder.encode(text, com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M, Map.of(EncodeHintType.CHARACTER_SET, "UTF-8")).getMatrix();
            var out = new java.util.ArrayList<String>();
            String blank = "0".repeat(m.getWidth() + 8);
            for (int i = 0; i < 4; i++) out.add(blank);
            for (int y = 0; y < m.getHeight(); y++) {
                var b = new StringBuilder("0000");
                for (int x = 0; x < m.getWidth(); x++) b.append(m.get(x, y) == 1 ? '1' : '0');
                out.add(b.append("0000").toString());
            }
            for (int i = 0; i < 4; i++) out.add(blank);
            return out;
        } catch (WriterException e) { throw new IllegalStateException(e); }
    }

    public static boolean hasQr(BufferedImage im) {
        for (int side : new int[]{1200, 600}) {
            try {
                var bmp = new BinaryBitmap(new HybridBinarizer(new BufferedImageLuminanceSource(fit(im, side, side))));
                if (new QRCodeMultiReader().decodeMultiple(bmp, Map.of(DecodeHintType.TRY_HARDER, true)).length > 0) return true;
            } catch (NotFoundException ignored) { /* 没有二维码 */ }
        }
        return false;
    }

    // ---- 不可见水印：把 32 位会员 id 重复写进 8×8 小块的明暗差里，照片被盗用时可以查出来源账号
    private static final int BITS = 32;

    private static int[] order(int blocks) {
        int[] o = new int[blocks];
        Random r = new Random(20261211L);
        for (int i = 0; i < blocks; i++) o[i] = r.nextInt(BITS) | (r.nextBoolean() ? 64 : 0);
        return o;
    }

    public static BufferedImage watermark(BufferedImage src, int id) {
        BufferedImage im = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_RGB);
        im.createGraphics().drawImage(src, 0, 0, null);
        int bw = im.getWidth() / 8, bh = im.getHeight() / 8;
        int[] ord = order(bw * bh);
        for (int by = 0; by < bh; by++) for (int bx = 0; bx < bw; bx++) {
            int o = ord[by * bw + bx];
            int sign = ((id >>> (o & 63) & 1) == 1 ? 1 : -1) * ((o & 64) != 0 ? 1 : -1);
            for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++) {
                int d = 3 * sign * (x < 4 ? 1 : -1);
                int p = im.getRGB(bx * 8 + x, by * 8 + y);
                im.setRGB(bx * 8 + x, by * 8 + y, cl((p >> 16 & 255) + d) << 16 | cl((p >> 8 & 255) + d) << 8 | cl((p & 255) + d));
            }
        }
        return im;
    }

    public static int readWatermark(BufferedImage im) {
        int bw = im.getWidth() / 8, bh = im.getHeight() / 8;
        int[] ord = order(bw * bh);
        double[] sum = new double[BITS];
        for (int by = 0; by < bh; by++) for (int bx = 0; bx < bw; bx++) {
            int o = ord[by * bw + bx], diff = 0;
            for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++) diff += (x < 4 ? 1 : -1) * lum(im.getRGB(bx * 8 + x, by * 8 + y));
            // 截断大的差值：轮廓边缘不应盖过水印
            sum[o & 63] += Math.clamp(diff / 32.0, -8, 8) * ((o & 64) != 0 ? 1 : -1);
        }
        int id = 0;
        for (int i = 0; i < BITS; i++) if (sum[i] > 0) id |= 1 << i;
        return id;
    }

    private static int cl(int v) { return Math.clamp(v, 0, 255); }

    private Images() {}
}
