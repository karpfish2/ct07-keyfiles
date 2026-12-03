package io.github.keyfiles;

import android.content.Context;
import android.graphics.Canvas;
import android.text.TextPaint;

/** Экран просмотра текста: строки уже разбиты по ширине (starts/ends), рисуются только видимые. */
final class TextPage extends BaseView {
    String name = "", status;
    String body;
    int[] starts = new int[0], ends = new int[0];
    int lines, top;

    TextPage(Context c) {
        super(c);
    }

    float textSize() {
        return 15 * sp;
    }

    float lineH() {
        return textSize() * 1.35f;
    }

    float textWidth() {
        return getWidth() - 20 * d;
    }

    int visible() {
        return Math.max(1, (int) ((getHeight() - softH() - headH() - 4 * d) / lineH()));
    }

    void clampTop() {
        top = Math.max(0, Math.min(top, lines - visible()));
    }

    /** Кисть для разбиения строк в рабочем потоке (копия, чтобы не трогать UI-кисть). */
    TextPaint wrapPaint() {
        TextPaint p = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
        p.setTypeface(regular);
        p.setTextSize(textSize());
        return p;
    }

    int percent() {
        if (lines <= visible()) return 100;
        return Math.round(100f * Math.min(lines, top + visible()) / lines);
    }

    @Override
    void drawContent(Canvas c, int w, float bottom) {
        drawHeader(c, w, name, body != null && status == null ? percent() + " %" : null);
        float y0 = headH() + 2 * d;
        if (body == null || status != null) {
            set(regular, 15 * sp, t.onSurfaceVariant);
            center(c, status != null ? status : "Загрузка…", w / 2f, mid(y0 + (bottom - y0) * 0.4f));
            return;
        }
        if (lines == 0) {
            set(regular, 15 * sp, t.onSurfaceVariant);
            center(c, "Файл пуст", w / 2f, mid(y0 + (bottom - y0) * 0.4f));
            return;
        }
        set(regular, textSize(), t.onSurface);
        float lh = lineH();
        int vis = visible();
        clampTop();
        float base = y0 - text.ascent() + (lh - (text.descent() - text.ascent())) / 2;
        for (int k = top; k < Math.min(lines, top + vis); k++, base += lh) {
            c.drawText(body, starts[k], ends[k], 10 * d, base, text);
        }
        drawScrollbar(c, w, y0, bottom, top, vis, lines);
    }
}
