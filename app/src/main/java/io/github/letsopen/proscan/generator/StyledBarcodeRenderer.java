package io.github.letsopen.proscan.generator;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;

import com.google.zxing.common.BitMatrix;

/**
 * 一维条码卡片渲染器：条纹宽度按模块等比绘制，不插值、不压缩。
 * <p>
 * 提供横向与纵向两种版式：纵向版式把模块序列沿画布长边排列，条纹横向延伸，
 * 同样像素预算下可获得更长的条纹与更厚的模块，手机上显示时更易被扫出。
 * 两种版式都保留完整静区，明文始终横向排版。
 */
public final class StyledBarcodeRenderer {
    private StyledBarcodeRenderer() {}

    /** 横向版式（1200x600 量级）。 */
    public static Bitmap render(BitMatrix matrix, CodeStyleConfig config, int width, int height, String content) {
        return draw(matrix, config, width, height, content, false);
    }

    /** 纵向版式（600x1200 量级），模块序列沿长边排列。 */
    public static Bitmap renderVertical(BitMatrix matrix, CodeStyleConfig config, int width, int height, String content) {
        return draw(matrix, config, width, height, content, true);
    }

    private static Bitmap draw(BitMatrix matrix, CodeStyleConfig config, int width, int height,
                               String content, boolean vertical) {
        BarcodeStyle style = config.getBarcodeStyle();
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        bitmap.setHasAlpha(false);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.WHITE);
        // 横向版式沿用 1200x600 为基准；纵向版式以短边 600 为基准，保证内边距与字号比例一致。
        float density = vertical ? Math.min(width, height) / 600f : width / 1200f;
        RectF card = new RectF(24 * density, 24 * density, width - 24 * density, height - 24 * density);
        Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        cardPaint.setColor(Color.WHITE);
        canvas.drawRoundRect(card, 24 * density, 24 * density, cardPaint);

        Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        barPaint.setColor(style.getForeground());
        Paint textPaint = textPaint(style, density);
        String displayText = displayText(config, content);
        float lineHeight = textPaint.descent() - textPaint.ascent();

        if (vertical) drawVertical(canvas, matrix, style, density, card, barPaint, textPaint,
                displayText, lineHeight, width);
        else drawHorizontal(canvas, matrix, style, density, card, barPaint, textPaint, displayText);
        return bitmap;
    }

    /** 横向：条纹竖向，模块序列沿 X 轴。 */
    private static void drawHorizontal(Canvas canvas, BitMatrix matrix, BarcodeStyle style, float density,
                                       RectF card, Paint barPaint, Paint textPaint, String displayText) {
        float moduleWidth = Math.max(1f, (float) Math.floor((card.width() - 192 * density) / matrix.getWidth()));
        float barsWidth = matrix.getWidth() * moduleWidth;
        float left = card.centerX() - barsWidth / 2f;
        float top = card.top + 96 * density;
        float barHeight = style == BarcodeStyle.MINIMAL ? 248 * density : 304 * density;
        float bottom = top + barHeight;
        Path path = new Path();
        int runStart = -1;
        for (int x = 0; x <= matrix.getWidth(); x++) {
            boolean dark = x < matrix.getWidth() && matrix.get(x, 0);
            if (dark && runStart < 0) runStart = x;
            if (!dark && runStart >= 0) {
                float l = left + runStart * moduleWidth;
                float r = left + x * moduleWidth;
                drawBar(canvas, path, new RectF(l, top, r, bottom), style, density, barPaint);
                runStart = -1;
            }
        }
        canvas.drawText(displayText, card.centerX(), bottom + 96 * density, textPaint);
    }

    /** 纵向：条纹横向，模块序列沿 Y 轴；明文在其下方横向排版。 */
    private static void drawVertical(Canvas canvas, BitMatrix matrix, BarcodeStyle style, float density,
                                     RectF card, Paint barPaint, Paint textPaint, String displayText,
                                     float lineHeight, int width) {
        int modules = matrix.getWidth();
        // 文字预留区域：字号 + 与条纹的呼吸间距。
        float textTop = card.bottom - lineHeight - 72 * density;
        float barsTop = card.top + 96 * density;
        float barsBottom = textTop - 56 * density;
        float moduleUnit = Math.max(1f, (float) Math.floor((barsBottom - barsTop) / modules));
        float barsHeight = moduleUnit * modules;
        // 纵向版式中条纹长度即水平可用宽度；极简风格更修长，两侧留白更多。
        float sideInset = style == BarcodeStyle.MINIMAL ? 96 * density : 72 * density;
        float left = card.left + sideInset;
        float right = card.right - sideInset;
        float top = barsTop + (barsBottom - barsTop - barsHeight) / 2f;
        Path path = new Path();
        int runStart = -1;
        for (int y = 0; y <= modules; y++) {
            boolean dark = y < modules && moduleDark(matrix, y);
            if (dark && runStart < 0) runStart = y;
            if (!dark && runStart >= 0) {
                drawBar(canvas, path, new RectF(left, top + runStart * moduleUnit,
                        right, top + y * moduleUnit), style, density, barPaint);
                runStart = -1;
            }
        }
        canvas.drawText(displayText, width / 2f, textTop + lineHeight - textPaint.descent() + 12 * density, textPaint);
    }

    /** 一维矩阵按行读取；zxing 的 1D 输出在任意行保持一致。 */
    private static boolean moduleDark(BitMatrix matrix, int index) {
        if (index >= matrix.getWidth()) return false;
        return matrix.get(index, 0);
    }

    private static void drawBar(Canvas canvas, Path path, RectF rect, BarcodeStyle style,
                                float density, Paint paint) {
        float radius = style.getEndRadius() * density;
        if (radius <= 0) {
            canvas.drawRect(rect, paint);
        } else {
            // 只对条纹端点做轻微圆角收口，不改变另一方向的模块宽度。
            path.reset();
            path.addRoundRect(rect, new float[]{radius, radius, radius, radius,
                    radius, radius, radius, radius}, Path.Direction.CW);
            canvas.drawPath(path, paint);
        }
    }

    private static Paint textPaint(BarcodeStyle style, float density) {
        Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        textPaint.setColor(style.getTextColor());
        textPaint.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL));
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize((style == BarcodeStyle.MINIMAL ? 38f : 44f) * density);
        textPaint.setLetterSpacing(style == BarcodeStyle.MINIMAL ? 0.10f : 0.14f);
        return textPaint;
    }

    private static String displayText(CodeStyleConfig config, String content) {
        return "EAN13".equals(config.getBarcodeFormat()) && content.length() == 13
                ? content.charAt(0) + "  " + content.substring(1, 7) + "  " + content.substring(7)
                : content;
    }
}
