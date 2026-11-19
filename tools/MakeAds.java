import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/**
 * Draws the roadside advertising strip (assets/textures/race/ads.png): six mock ads, Tamil and Hindi with an English
 * line, for invented businesses only (no real brands). Run: java tools/MakeAds.java [fontDir] [out.png].
 * The text is set in Noto Sans (SIL Open Font License), shaped by the JDK so the Tamil and Devanagari conjuncts are right.
 */
public final class MakeAds {
    static final int W = 512, H = 64;

    record Ad(String bg, String fg, String accent, String headline, String headlineFont, String caption) {}

    static final Ad[] ADS = {
            new Ad("E8742A", "FFFFFF", "FFE9B0", "சூடான ஃபில்டர் காபி", "NotoSansTamil-Bold.ttf", "KAAPI KADAI  ·  FILTER COFFEE"),
            new Ad("1F8A4C", "FFFFFF", "D8F5B0", "நம்ம ஊரு தோசை", "NotoSansTamil-Bold.ttf", "NAMMA OORU DOSAI  ·  HOT & CRISPY"),
            new Ad("F5B800", "1A1410", "7A2E00", "चाय की चुस्की", "NotoSansDevanagari-Bold.ttf", "CHAI CHUSKI  ·  MASALA CHAI"),
            new Ad("2D3A8C", "FFFFFF", "FFD24A", "வேகா டயர்கள்", "NotoSansTamil-Bold.ttf", "VEGA TYRES  ·  PAKKA GRIP"),
            new Ad("C8202A", "FFFFFF", "FFE08A", "तेज़ चलो एनर्जी", "NotoSansDevanagari-Bold.ttf", "TEZ CHALO ENERGY  ·  CHARGE UP"),
            new Ad("00A3B4", "10131C", "FFFFFF", "மெட்ராஸ் ஸ்வீட்ஸ்", "NotoSansTamil-Bold.ttf", "MADRAS MITHAI  ·  FRESH SWEETS"),
    };

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        String dir = args.length > 0 ? args[0] : "/usr/share/fonts/noto";
        String out = args.length > 1 ? args[1] : "assets/textures/race/ads.png";
        BufferedImage img = new BufferedImage(W * ADS.length, H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        Font latin = Font.createFont(Font.TRUETYPE_FONT, new File(dir, "NotoSans-Bold.ttf"));
        for (int i = 0; i < ADS.length; i++) {
            Ad a = ADS[i];
            int x0 = i * W;
            g.setColor(Color.decode("#" + a.bg()));
            g.fillRect(x0, 0, W, H);
            g.setColor(new Color(0, 0, 0, 60));              // a darker footer band and a thin frame, like a printed board
            g.fillRect(x0, H - 14, W, 14);
            g.setColor(Color.decode("#" + a.accent()));
            g.fillRect(x0, 0, 8, H);
            g.fillRect(x0 + W - 8, 0, 8, H);
            Font head = Font.createFont(Font.TRUETYPE_FONT, new File(dir, a.headlineFont())).deriveFont(34f);
            g.setFont(head);
            g.setColor(Color.decode("#" + a.fg()));
            FontMetrics fm = g.getFontMetrics();
            g.drawString(a.headline(), x0 + (W - fm.stringWidth(a.headline())) / 2, 38);
            g.setFont(latin.deriveFont(11f));
            g.setColor(Color.decode("#" + a.accent()));
            fm = g.getFontMetrics();
            g.drawString(a.caption(), x0 + (W - fm.stringWidth(a.caption())) / 2, H - 3);
        }
        g.dispose();
        File f = new File(out);
        f.getParentFile().mkdirs();
        ImageIO.write(img, "png", f);
        System.out.println("wrote " + f + " " + img.getWidth() + "x" + img.getHeight());
    }
}
