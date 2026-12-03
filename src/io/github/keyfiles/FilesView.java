package io.github.keyfiles;

import android.content.Context;
import android.graphics.Canvas;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Список файлов, экран «Места», прогресс операции и карточка ввода имени. */
final class FilesView extends BaseView {
    List<Fs.Entry> items = new ArrayList<>();
    final Set<String> marked = new HashSet<>();
    int sel;
    private int listTop;
    String title = "", pathLine = "", chip, empty = "Папка пуста";
    boolean loading;

    Fs.Progress progress;
    String inputTitle; // не null — показана карточка ввода (сам EditText лежит поверх)

    FilesView(Context c) {
        super(c);
    }

    Fs.Entry current() {
        return sel >= 0 && sel < items.size() ? items.get(sel) : null;
    }

    private float pathH() {
        return 12 * sp * 1.7f;
    }

    float rowH() {
        return (16 + 13) * sp * 1.4f + 10 * d;
    }

    int pageRows() {
        return Math.max(1, (int) ((getHeight() - softH() - headH() - pathH()) / rowH()));
    }

    /** Верх карточки ввода — активити ставит EditText чуть ниже заголовка карточки. */
    float inputCardTop() {
        return getHeight() * 0.22f;
    }

    float inputTitleH() {
        return 17 * sp * 2.4f;
    }

    @Override
    void drawContent(Canvas c, int w, float bottom) {
        drawHeader(c, w, title, chip);
        float top = headH();
        set(regular, 12 * sp, t.onSurfaceVariant);
        c.drawText(fitStart(pathLine, w - 24 * d), 12 * d, top + 12 * sp, text);
        top += pathH();

        int n = items.size();
        if (n == 0) {
            set(regular, 15 * sp, t.onSurfaceVariant);
            center(c, loading ? "Загрузка…" : empty, w / 2f, mid(top + (bottom - top) * 0.4f));
            return;
        }
        float rh = rowH();
        int vis = Math.max(1, (int) ((bottom - top) / rh));
        if (sel < listTop) listTop = sel;
        if (sel >= listTop + vis) listTop = sel - vis + 1;
        if (listTop > Math.max(0, n - vis)) listTop = Math.max(0, n - vis);
        if (listTop < 0) listTop = 0;
        float y = top, icon = Math.min(rh - 10 * d, 26 * d * Math.min(fontScale, 1.15f));
        for (int k = listTop; k < Math.min(n, listTop + vis); k++, y += rh) {
            Fs.Entry e = items.get(k);
            boolean on = k == sel, mk = marked.contains(e.name);
            int bg = t.surface;
            if (on || mk) {
                bg = on ? t.primaryContainer : t.secondaryContainer;
                fill.setColor(bg);
                r.set(4 * d, y + 2 * d, w - 6 * d, y + rh - 2 * d);
                c.drawRoundRect(r, 14 * d, 14 * d, fill);
            }
            float ix = 8 * d + icon / 2 + 2 * d, iy = y + rh / 2;
            Icons.draw(c, fill, stroke, path, r, e.place ? Store.T_DIR : e.type, ix, iy, icon,
                    Icons.color(t, e.place ? Store.T_DIR : e.type), bg);
            if (mk) Icons.check(c, fill, stroke, path, ix + icon * 0.36f, iy + icon * 0.3f, icon * 0.24f,
                    t.primary, t.onPrimary);
            float left = ix + icon / 2 + 8 * d, right = w - 12 * d;
            int fg = on ? t.onPrimaryContainer : mk ? t.onSecondaryContainer : t.onSurface;
            set(on ? medium : regular, 16 * sp, fg);
            float b1 = y + 5 * d + 16 * sp * 1.1f;
            float nameRight = right;
            if (e.used >= 0) { // заполненность тома — полоса справа от названия
                float bw = (right - left) * 0.2f, th = 3 * d, cy = b1 - 16 * sp * 0.35f;
                float bx = right - bw;
                fill.setColor(on ? ThemeColors.withAlpha(t.onPrimaryContainer, 0x40) : t.surfaceContainerHighest);
                r.set(bx, cy - th, right, cy + th);
                c.drawRoundRect(r, th, th, fill);
                fill.setColor(e.used > 0.9f ? t.error : t.primary);
                r.set(bx, cy - th, bx + Math.max(2 * th, bw * e.used), cy + th);
                c.drawRoundRect(r, th, th, fill);
                nameRight = bx - 8 * d;
            }
            set(on ? medium : regular, 16 * sp, fg);
            c.drawText(fit(e.name, nameRight - left), left, b1, text);
            set(regular, 13 * sp, on ? t.onPrimaryContainer : mk ? t.onSecondaryContainer : t.onSurfaceVariant);
            if (e.sub != null) c.drawText(fit(e.sub, right - left), left, b1 + 13 * sp * 1.45f, text);
        }
        drawScrollbar(c, w, top, bottom, listTop, vis, n);
    }

    @Override
    void drawOverlay(Canvas c, int w, int h) {
        if (progress != null) drawProgress(c, w, h);
        else if (inputTitle != null) drawInput(c, w, h);
    }

    private void drawCard(Canvas c, int w, float top, float bottom) {
        fill.setColor(t.scrim);
        c.drawRect(0, 0, w, getHeight(), fill);
        fill.setColor(t.surfaceContainerHigh);
        r.set(8 * d, top, w - 8 * d, bottom);
        c.drawRoundRect(r, 20 * d, 20 * d, fill);
    }

    private void drawInput(Canvas c, int w, int h) {
        float top = inputCardTop();
        float bottom = top + inputTitleH() + 17 * sp * 2.6f + 13 * sp * 2.2f + 8 * d;
        drawCard(c, w, top, bottom);
        set(medium, 17 * sp, t.onSurface);
        c.drawText(fit(inputTitle, w - 48 * d), 22 * d, mid(top + inputTitleH() / 2 + 2 * d), text);
        set(regular, 12 * sp, t.onSurfaceVariant);
        c.drawText(fit("OK — готово · Правая — стереть", w - 48 * d), 22 * d, bottom - 10 * d, text);
    }

    private void drawProgress(Canvas c, int w, int h) {
        Fs.Progress p = progress;
        float top = h * 0.25f, bottom = top + 17 * sp * 2.4f + 14 * sp * 4.2f + 24 * d;
        drawCard(c, w, top, bottom);
        float x0 = 22 * d, x1 = w - 22 * d;
        set(medium, 17 * sp, t.onSurface);
        float y = top + 17 * sp * 1.7f;
        c.drawText(fit(p.title, x1 - x0), x0, y, text);
        set(regular, 14 * sp, t.onSurfaceVariant);
        y += 14 * sp * 1.8f;
        c.drawText(fit(p.counting ? "Подсчёт…" : p.current, x1 - x0), x0, y, text);
        // полоса
        float frac;
        String info;
        if (p.totalBytes > 0) {
            frac = Math.min(1f, p.doneBytes / (float) p.totalBytes);
            info = Store.size(p.doneBytes) + " из " + Store.size(p.totalBytes);
        } else {
            frac = p.totalFiles > 0 ? Math.min(1f, p.doneFiles / (float) p.totalFiles) : 0;
            info = p.doneFiles + " из " + p.totalFiles;
        }
        y += 12 * d;
        float tr = 3 * d;
        fill.setColor(t.surfaceContainerHighest);
        r.set(x0, y - tr, x1, y + tr);
        c.drawRoundRect(r, tr, tr, fill);
        fill.setColor(t.primary);
        r.set(x0, y - tr, x0 + (x1 - x0) * frac, y + tr);
        if (frac > 0) c.drawRoundRect(r, tr, tr, fill);
        y += 14 * sp * 1.9f;
        set(regular, 13 * sp, t.onSurfaceVariant);
        c.drawText(p.counting ? "" : info, x0, y, text);
        String pct = p.counting ? "" : Math.round(frac * 100) + " %";
        c.drawText(pct, x1 - text.measureText(pct), y, text);
    }
}
