package io.github.keyfiles;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

/** Значки типов файлов, нарисованные примитивами (дешевле битмапов, любой размер и цвет). */
final class Icons {
    private Icons() {}

    /** Цвет значка для типа: свой оттенок у каждого типа, светлота под тему. */
    static int color(ThemeColors t, int type) {
        double h;
        switch (type) {
            case Store.T_DIR: return t.primary;
            case Store.T_IMAGE: h = 145; break;
            case Store.T_VIDEO: h = 25; break;
            case Store.T_AUDIO: h = 310; break;
            case Store.T_TEXT: h = 255; break;
            case Store.T_APK: h = 130; break;
            case Store.T_ARCHIVE: h = 75; break;
            case Store.T_DOC: h = 0; break;
            default: return t.onSurfaceVariant;
        }
        return ThemeColors.tone(h, 45, t.dark ? 78 : 42);
    }

    /** Значок размера s (сторона квадрата) с центром в (cx, cy). */
    static void draw(Canvas c, Paint fill, Paint stroke, Path p, RectF r, int type, float cx, float cy, float s,
                     int color, int bg) {
        float x0 = cx - s / 2, y0 = cy - s / 2, u = s / 24f;
        fill.setColor(color);
        if (type == Store.T_DIR) {
            // папка: язычок + корпус
            r.set(x0 + 2 * u, y0 + 4 * u, x0 + 11 * u, y0 + 9 * u);
            c.drawRoundRect(r, 1.5f * u, 1.5f * u, fill);
            r.set(x0 + 2 * u, y0 + 6.5f * u, x0 + 22 * u, y0 + 20 * u);
            c.drawRoundRect(r, 2 * u, 2 * u, fill);
            return;
        }
        // лист с загнутым углом
        float l = x0 + 4.5f * u, rt = x0 + 19.5f * u, tp = y0 + 2 * u, bt = y0 + 22 * u, fold = 5 * u;
        p.reset();
        p.moveTo(l + u, tp);
        p.lineTo(rt - fold, tp);
        p.lineTo(rt, tp + fold);
        p.lineTo(rt, bt - u);
        p.quadTo(rt, bt, rt - u, bt);
        p.lineTo(l + u, bt);
        p.quadTo(l, bt, l, bt - u);
        p.lineTo(l, tp + u);
        p.quadTo(l, tp, l + u, tp);
        p.close();
        c.drawPath(p, fill);
        // загиб
        fill.setColor(ThemeColors.withAlpha(bg, 0x70));
        p.reset();
        p.moveTo(rt - fold, tp);
        p.lineTo(rt - fold, tp + fold);
        p.lineTo(rt, tp + fold);
        p.close();
        c.drawPath(p, fill);
        // символ типа — цветом фона
        fill.setColor(bg);
        stroke.setColor(bg);
        stroke.setStrokeWidth(1.6f * u);
        float mx = (l + rt) / 2, my = y0 + 14.5f * u;
        switch (type) {
            case Store.T_IMAGE:
                p.reset();
                p.moveTo(l + 2 * u, my + 4 * u);
                p.lineTo(mx - u, my - 1.5f * u);
                p.lineTo(mx + 1.5f * u, my + 1.5f * u);
                p.lineTo(mx + 3 * u, my);
                p.lineTo(rt - 2 * u, my + 4 * u);
                p.close();
                c.drawPath(p, fill);
                c.drawCircle(mx + 2.5f * u, my - 4 * u, 1.4f * u, fill);
                break;
            case Store.T_VIDEO:
                p.reset();
                p.moveTo(mx - 2.5f * u, my - 3.5f * u);
                p.lineTo(mx + 3.5f * u, my);
                p.lineTo(mx - 2.5f * u, my + 3.5f * u);
                p.close();
                c.drawPath(p, fill);
                break;
            case Store.T_AUDIO:
                c.drawCircle(mx - 1.5f * u, my + 2.5f * u, 2 * u, fill);
                c.drawLine(mx + 0.4f * u, my + 2.5f * u, mx + 0.4f * u, my - 4 * u, stroke);
                c.drawLine(mx + 0.4f * u, my - 4 * u, mx + 3 * u, my - 2.5f * u, stroke);
                break;
            case Store.T_TEXT:
            case Store.T_DOC:
                for (int k = 0; k < 3; k++) {
                    float y = my - 3 * u + k * 3 * u;
                    c.drawLine(l + 3 * u, y, (k == 2 ? mx + u : rt - 3 * u), y, stroke);
                }
                break;
            case Store.T_APK:
                r.set(mx - 4 * u, my - 2.5f * u, mx + 4 * u, my + 4.5f * u);
                c.drawRoundRect(r, u, u, fill);
                r.set(mx - 4 * u, my - 6 * u, mx + 4 * u, my + 1 * u);
                c.drawArc(r, 180, 180, true, fill);
                break;
            case Store.T_ARCHIVE:
                for (int k = 0; k < 4; k++) {
                    float y = tp + 2 * u + k * 2.4f * u;
                    r.set(mx - (k % 2 == 0 ? 2 : 0) * u, y, mx + (k % 2 == 0 ? 0 : 2) * u, y + 1.4f * u);
                    c.drawRect(r, fill);
                }
                r.set(mx - 2 * u, my + 0.5f * u, mx + 2 * u, my + 4.5f * u);
                c.drawRoundRect(r, u, u, fill);
                break;
        }
    }

    /** Галочка отметки в кружке. */
    static void check(Canvas c, Paint fill, Paint stroke, Path p, float cx, float cy, float rad, int bg, int fg) {
        fill.setColor(bg);
        c.drawCircle(cx, cy, rad, fill);
        stroke.setColor(fg);
        stroke.setStrokeWidth(rad * 0.28f);
        p.reset();
        p.moveTo(cx - rad * 0.45f, cy + rad * 0.02f);
        p.lineTo(cx - rad * 0.12f, cy + rad * 0.35f);
        p.lineTo(cx + rad * 0.48f, cy - rad * 0.3f);
        c.drawPath(p, stroke);
    }
}
