package pt.inputrecorder;

import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL11;

/** Shapes, icons and crisp text for the recorder screens. Coordinates are GUI pixels. */
final class ClickGuiRenderer {
    final Text small, regular, bold, title;
    private final int scale;

    ClickGuiRenderer(int scale) {
        this.scale = scale;
        small = new Text(7, false, scale);
        regular = new Text(9, false, scale);
        bold = new Text(9, true, scale);
        title = new Text(12, true, scale);
    }

    int scale() { return scale; }

    void close() { small.close(); regular.close(); bold.close(); title.close(); }

    static void color(int argb) {
        GlStateManager.color((argb >> 16 & 255) / 255f, (argb >> 8 & 255) / 255f,
                (argb & 255) / 255f, (argb >>> 24) / 255f);
    }

    static int alpha(int argb, float factor) {
        int alpha = Math.round((argb >>> 24) * Math.max(0, Math.min(1, factor)));
        return alpha << 24 | (argb & 0xFFFFFF);
    }

    static int mix(int a, int b, float t) {
        t = Math.max(0, Math.min(1, t));
        int result = 0;
        for (int shift = 0; shift < 32; shift += 8) {
            int from = a >>> shift & 255, to = b >>> shift & 255;
            result |= Math.round(from + (to - from) * t) << shift;
        }
        return result;
    }

    private static void begin(int argb) {
        GlStateManager.disableTexture2D();
        GlStateManager.enableBlend();
        GlStateManager.disableAlpha();
        GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
        color(argb);
    }

    private static void end() {
        GlStateManager.enableTexture2D();
        GlStateManager.color(1, 1, 1, 1);
    }

    /** Draws the outline again with line smoothing, which softens the jagged edge of a filled shape. */
    private static void smoothEdge(float[] points, float width) {
        GL11.glEnable(GL11.GL_LINE_SMOOTH);
        GL11.glHint(GL11.GL_LINE_SMOOTH_HINT, GL11.GL_NICEST);
        GL11.glLineWidth(width);
        GL11.glBegin(GL11.GL_LINE_LOOP);
        for (int i = 0; i < points.length; i += 2) GL11.glVertex2f(points[i], points[i + 1]);
        GL11.glEnd();
        GL11.glLineWidth(1);
        GL11.glDisable(GL11.GL_LINE_SMOOTH);
    }

    private static float[] roundedPath(float x, float y, float w, float h, float radius) {
        radius = Math.max(0, Math.min(radius, Math.min(w, h) / 2));
        int steps = radius < 0.5f ? 0 : 6;
        float[] points = new float[4 * (steps + 1) * 2];
        int n = 0;
        for (int corner = 0; corner < 4; corner++) {
            float cx = corner == 0 || corner == 3 ? x + w - radius : x + radius;
            float cy = corner < 2 ? y + h - radius : y + radius;
            for (int step = 0; step <= steps; step++) {
                double angle = Math.toRadians(corner * 90 + (steps == 0 ? 0 : step * 90.0 / steps));
                points[n++] = cx + (float) Math.cos(angle) * radius;
                points[n++] = cy + (float) Math.sin(angle) * radius;
            }
        }
        return points;
    }

    static void rect(float x, float y, float w, float h, int argb) {
        if (w <= 0 || h <= 0) return;
        begin(argb);
        GL11.glBegin(GL11.GL_QUADS);
        GL11.glVertex2f(x, y); GL11.glVertex2f(x, y + h); GL11.glVertex2f(x + w, y + h); GL11.glVertex2f(x + w, y);
        GL11.glEnd();
        end();
    }

    static void rounded(float x, float y, float w, float h, float radius, int argb) {
        if (w <= 0 || h <= 0 || (argb >>> 24) == 0) return;
        float[] points = roundedPath(x, y, w, h, radius);
        begin(argb);
        GL11.glBegin(GL11.GL_TRIANGLE_FAN);
        GL11.glVertex2f(x + w / 2, y + h / 2);
        for (int i = 0; i < points.length; i += 2) GL11.glVertex2f(points[i], points[i + 1]);
        GL11.glVertex2f(points[0], points[1]);
        GL11.glEnd();
        smoothEdge(points, 1);
        end();
    }

    /** One GUI pixel wide border inside the given box. */
    static void outline(float x, float y, float w, float h, float radius, int argb) {
        if (w <= 0 || h <= 0) return;
        float inset = 0.5f;
        float[] points = roundedPath(x + inset, y + inset, w - inset * 2, h - inset * 2, radius - inset);
        begin(argb);
        GL11.glEnable(GL11.GL_LINE_SMOOTH);
        GL11.glLineWidth(scaleFactor());
        GL11.glBegin(GL11.GL_LINE_LOOP);
        for (int i = 0; i < points.length; i += 2) GL11.glVertex2f(points[i], points[i + 1]);
        GL11.glEnd();
        GL11.glLineWidth(1);
        GL11.glDisable(GL11.GL_LINE_SMOOTH);
        end();
    }

    static void circle(float cx, float cy, float radius, int argb) {
        float[] points = new float[48];
        for (int i = 0; i < 24; i++) {
            double angle = Math.PI * 2 * i / 24;
            points[i * 2] = cx + (float) Math.cos(angle) * radius;
            points[i * 2 + 1] = cy + (float) Math.sin(angle) * radius;
        }
        polygon(points, argb, true);
    }

    static void line(float x1, float y1, float x2, float y2, float width, int argb) {
        begin(argb);
        GL11.glEnable(GL11.GL_LINE_SMOOTH);
        GL11.glLineWidth(width * scaleFactor());
        GL11.glBegin(GL11.GL_LINES);
        GL11.glVertex2f(x1, y1); GL11.glVertex2f(x2, y2);
        GL11.glEnd();
        GL11.glLineWidth(1);
        GL11.glDisable(GL11.GL_LINE_SMOOTH);
        end();
    }

    private static int scaleFactor() {
        return new net.minecraft.client.gui.ScaledResolution(Minecraft.getMinecraft()).getScaleFactor();
    }

    /** Convex polygon from x,y pairs. */
    static void polygon(float[] points, int argb, boolean smooth) {
        begin(argb);
        GL11.glBegin(GL11.GL_TRIANGLE_FAN);
        for (int i = 0; i < points.length; i += 2) GL11.glVertex2f(points[i], points[i + 1]);
        GL11.glEnd();
        if (smooth) smoothEdge(points, 1);
        end();
    }

    static void playIcon(float cx, float cy, float size, int argb) {
        float half = size / 2;
        polygon(new float[] {cx - half * 0.8f, cy - half, cx - half * 0.8f, cy + half, cx + half, cy}, argb, true);
    }

    static void stopIcon(float cx, float cy, float size, int argb) {
        rounded(cx - size / 2, cy - size / 2, size, size, size * 0.2f, argb);
    }

    static void trashIcon(float cx, float cy, int argb) {
        rounded(cx - 4, cy - 3.5f, 8, 1.2f, 0.5f, argb);
        rounded(cx - 1.5f, cy - 4.7f, 3, 1.4f, 0.5f, argb);
        polygon(new float[] {cx - 3.2f, cy - 1.6f, cx - 2.6f, cy + 4.5f, cx + 2.6f, cy + 4.5f, cx + 3.2f, cy - 1.6f}, argb, true);
    }

    static void searchIcon(float cx, float cy, int argb) {
        ring(cx - 1, cy - 1, 3.2f, 1.2f, argb);
        line(cx + 1.4f, cy + 1.4f, cx + 4, cy + 4, 1.3f, argb);
    }

    static void ring(float cx, float cy, float radius, float width, int argb) {
        begin(argb);
        GL11.glBegin(GL11.GL_TRIANGLE_STRIP);
        for (int i = 0; i <= 32; i++) {
            double angle = Math.PI * 2 * i / 32;
            float cos = (float) Math.cos(angle), sin = (float) Math.sin(angle);
            GL11.glVertex2f(cx + cos * radius, cy + sin * radius);
            GL11.glVertex2f(cx + cos * (radius - width), cy + sin * (radius - width));
        }
        GL11.glEnd();
        end();
    }

    static void refreshIcon(float cx, float cy, int argb) {
        begin(argb);
        GL11.glBegin(GL11.GL_TRIANGLE_STRIP);
        for (int i = 0; i <= 20; i++) {
            double angle = Math.toRadians(-60 + i * 13.5);
            float cos = (float) Math.cos(angle), sin = (float) Math.sin(angle);
            GL11.glVertex2f(cx + cos * 4, cy + sin * 4);
            GL11.glVertex2f(cx + cos * 2.8f, cy + sin * 2.8f);
        }
        GL11.glEnd();
        end();
        double tip = Math.toRadians(-60);
        float tx = cx + (float) Math.cos(tip) * 3.4f, ty = cy + (float) Math.sin(tip) * 3.4f;
        polygon(new float[] {tx - 2.6f, ty - 0.6f, tx + 1.6f, ty - 2.2f, tx + 0.6f, ty + 2.2f}, argb, true);
    }

    static void closeIcon(float cx, float cy, int argb) {
        line(cx - 3, cy - 3, cx + 3, cy + 3, 1.2f, argb);
        line(cx + 3, cy - 3, cx - 3, cy + 3, 1.2f, argb);
    }

    /** Arrow pointer for the replayed mouse, tip at (x, y). The outline is a fan around the tip. */
    static void cursor(float x, float y) {
        float[] shape = {x, y, x, y + 12, x + 3, y + 9, x + 5, y + 13, x + 7, y + 12, x + 5, y + 8, x + 9, y + 8};
        polygon(shape, 0xFFFFFFFF, false);
        begin(0xFF000000);
        GL11.glLineWidth(1.5f);
        GL11.glBegin(GL11.GL_LINE_LOOP);
        for (int i = 0; i < shape.length; i += 2) GL11.glVertex2f(shape[i], shape[i + 1]);
        GL11.glEnd();
        GL11.glLineWidth(1);
        end();
    }

    /** Text rendered from a font atlas built for the current GUI scale, so one atlas pixel is one screen pixel. */
    static final class Text {
        private static final String EXTRA = "…•–—→←↑↓";
        private static String regularFamily, boldFamily;
        private final Map<Character, Integer> extra = new HashMap<Character, Integer>();
        private final ResourceLocation texture;
        private final int scale, atlasSize, cellHeight, lineHeight, padX, padY;
        private final int[] gx, gy, gw, advance;

        Text(int size, boolean bold, int scale) {
            this.scale = scale;
            Font font = font(size * scale, bold);
            BufferedImage probe = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
            Graphics2D measure = probe.createGraphics();
            hints(measure);
            measure.setFont(font);
            FontMetrics metrics = measure.getFontMetrics();
            measure.dispose();
            int glyphs = 256 + EXTRA.length();
            gx = new int[glyphs]; gy = new int[glyphs]; gw = new int[glyphs]; advance = new int[glyphs];
            lineHeight = metrics.getAscent() + metrics.getDescent();
            // Accents above capitals and long descenders leave the line box; the padding keeps them in their own cell.
            padX = 2 + scale;
            padY = (int) Math.ceil(lineHeight * 0.35);
            cellHeight = lineHeight + padY * 2;
            for (int i = 0; i < EXTRA.length(); i++) extra.put(EXTRA.charAt(i), 256 + i);

            int size2 = 128;
            while (!pack(metrics, size2)) size2 *= 2;
            atlasSize = size2;
            BufferedImage atlas = new BufferedImage(atlasSize, atlasSize, BufferedImage.TYPE_INT_ARGB);
            Graphics2D graphics = atlas.createGraphics();
            hints(graphics);
            graphics.setFont(font);
            graphics.setColor(java.awt.Color.WHITE);
            for (int glyph = 32; glyph < glyphs; glyph++) {
                graphics.drawString(String.valueOf(character(glyph)), gx[glyph] + padX, gy[glyph] + padY + metrics.getAscent());
            }
            graphics.dispose();
            texture = Minecraft.getMinecraft().getTextureManager()
                    .getDynamicTextureLocation("inputrecorder_text", new DynamicTexture(atlas));
            Minecraft.getMinecraft().getTextureManager().bindTexture(texture);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        }

        private static void hints(Graphics2D graphics) {
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_OFF);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        }

        private static synchronized Font font(int pixels, boolean bold) {
            if (regularFamily == null) {
                List<String> families = Arrays.asList(GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames());
                regularFamily = first(families, "Segoe UI", "Helvetica Neue", "Inter", "Arial", "SansSerif");
                boldFamily = families.contains("Segoe UI Semibold") ? "Segoe UI Semibold" : null;
            }
            if (bold && boldFamily != null) return new Font(boldFamily, Font.PLAIN, pixels);
            return new Font(regularFamily, bold ? Font.BOLD : Font.PLAIN, pixels);
        }

        private static String first(List<String> available, String... wanted) {
            for (String name : wanted) if (available.contains(name)) return name;
            return "SansSerif";
        }

        private char character(int glyph) { return glyph < 256 ? (char) glyph : EXTRA.charAt(glyph - 256); }

        private boolean pack(FontMetrics metrics, int size) {
            int x = 0, y = 0;
            for (int glyph = 32; glyph < gx.length; glyph++) {
                advance[glyph] = metrics.charWidth(character(glyph));
                int width = advance[glyph] + padX * 2;
                if (x + width > size) { x = 0; y += cellHeight; }
                if (y + cellHeight > size) return false;
                gx[glyph] = x; gy[glyph] = y; gw[glyph] = width;
                x += width;
            }
            return true;
        }

        private int glyph(char value) {
            if (value >= 32 && value < 256) return value;
            Integer index = extra.get(value);
            return index != null ? index : '?';
        }

        float height() { return lineHeight / (float) scale; }

        float width(String value) {
            int total = 0;
            for (int i = 0; i < value.length(); i++) total += advance[glyph(value.charAt(i))];
            return total / (float) scale;
        }

        String trim(String value, float limit) {
            if (width(value) <= limit) return value;
            int end = value.length();
            while (end > 0 && width(value.substring(0, end)) + width("…") > limit) end--;
            return limit < width("…") ? "" : value.substring(0, end) + "…";
        }

        void centered(String value, float center, float y, int argb) { draw(value, center - width(value) / 2, y, argb); }

        void right(String value, float right, float y, int argb) { draw(value, right - width(value), y, argb); }

        /** y is the top of the line. */
        void draw(String value, float x, float y, int argb) {
            if (value.isEmpty() || (argb >>> 24) == 0) return;
            GlStateManager.enableTexture2D();
            GlStateManager.enableBlend();
            GlStateManager.disableAlpha();
            GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
            Minecraft.getMinecraft().getTextureManager().bindTexture(texture);
            color(argb);
            int penX = Math.round(x * scale), top = Math.round(y * scale) - padY;
            float inverse = 1f / scale, texel = 1f / atlasSize;
            GL11.glBegin(GL11.GL_QUADS);
            for (int i = 0; i < value.length(); i++) {
                int c = glyph(value.charAt(i));
                float left = (penX - padX) * inverse, right = left + gw[c] * inverse;
                float bottom = (top + cellHeight) * inverse, upper = top * inverse;
                float u = gx[c] * texel, v = gy[c] * texel, u2 = (gx[c] + gw[c]) * texel, v2 = (gy[c] + cellHeight) * texel;
                GL11.glTexCoord2f(u, v); GL11.glVertex2f(left, upper);
                GL11.glTexCoord2f(u, v2); GL11.glVertex2f(left, bottom);
                GL11.glTexCoord2f(u2, v2); GL11.glVertex2f(right, bottom);
                GL11.glTexCoord2f(u2, v); GL11.glVertex2f(right, upper);
                penX += advance[c];
            }
            GL11.glEnd();
            GlStateManager.color(1, 1, 1, 1);
        }

        private void close() { Minecraft.getMinecraft().getTextureManager().deleteTexture(texture); }
    }
}
