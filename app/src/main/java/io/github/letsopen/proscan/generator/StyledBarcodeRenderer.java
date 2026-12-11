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
 * 版式只有一个：上条码、下明文的卡片。纵向版式是该卡片整体顺时针旋转 90° 的结果，
 * 因此条码与文字始终保持同一变换关系——把手机横过来看，仍是“上面条码、下面文字”。
 * 两种方向都保留完整静区，条纹模块宽度不变。
 */
public final class StyledBarcodeRenderer {
    private StyledBarcodeRenderer() {}

    /** 横向版式（1200x600 量级）。 */
    public static Bitmap render(BitMatrix matrix, CodeStyleConfig config, int width, int height, String content) {
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        bitmap.setHasAlpha(false);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.WHITE);
        drawLabel(canvas, matrix, config, width, height, content);
        return bitmap;
    }

    /**
     * 纵向版式（600x1200 量级）：整张卡片逆时针旋转 90°，
     * 文字随条码一起转，不单独摆正。
     * 手机顺时针旋转 90° 后即为原版式：上面条码、下面文字。
     */
    public static Bitmap renderVertical(BitMatrix matrix, CodeStyleConfig config, int width, int height, String content) {
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        bitmap.setHasAlpha(false);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.WHITE);
        // 横向卡片尺寸为 (height x width)；先旋转再平移，使原坐标恰好落满画布，
        // 且原“顶部条码”落在画布左侧，转正后仍是条码在上。
        canvas.save();
        canvas.translate(0, height);
        canvas.rotate(-90);
        drawLabel(canvas, matrix, config, height, width, content);
        canvas.restore();
        return bitmap;
    }

    /** 在给定坐标系内绘制“上条码、下明文”的卡片，尺寸由 width/height 决定。 */
    private static void drawLabel(Canvas canvas, BitMatrix matrix, CodeStyleConfig config,
                                  int width, int height, String content) {
        BarcodeStyle style = config.getBarcodeStyle();
        float density = width / 1200f;
        RectF card = new RectF(24 * density, 24 * density, width - 24 * density, height - 24 * density);
        Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        cardPaint.setColor(Color.WHITE);
        canvas.drawRoundRect(card, 24 * density, 24 * density, cardPaint);

        float cardWidth = card.width();
        // zxing 的一维输出包含其静区，按完整模块矩阵等比绘制，不改变条纹宽度比例。
        float moduleWidth = (float) Math.floor((cardWidth - 192 * density) / matrix.getWidth());
        moduleWidth = Math.max(1f, moduleWidth);
        float barsWidth = matrix.getWidth() * moduleWidth;
        float left = card.centerX() - barsWidth / 2f;
        float top = card.top + 96 * density;
        float barHeight = style == BarcodeStyle.MINIMAL ? 248 * density : 304 * density;
        float bottom = top + barHeight;
        Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        barPaint.setColor(style.getForeground());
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

        // 明文与条纹底部保留呼吸间距，等宽字体居中。
        Paint textPaint = textPaint(style, density);
        String displayText = displayText(config, content);
        canvas.drawText(displayText, card.centerX(), bottom + 96 * density, textPaint);
    }

    private static void drawBar(Canvas canvas, Path path, RectF rect, BarcodeStyle style,
                                float density, Paint paint) {
        float radius = style.getEndRadius() * density;
        if (radius <= 0) {
            canvas.drawRect(rect, paint);
        } else {
            // 只对条纹端点做轻微圆角收口，不改变水平方向的模块宽度。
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
