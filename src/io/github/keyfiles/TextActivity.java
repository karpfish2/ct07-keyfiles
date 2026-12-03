package io.github.keyfiles;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.database.ContentObserver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.provider.OpenableColumns;
import android.text.TextPaint;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.util.ArrayList;
import java.util.List;

/**
 * Просмотр текстовых файлов. ↑/↓ — строка, ←/→ и * / # — страница, 2 — в начало, 8 — в конец,
 * левая — меню (шрифт, кодировка), зелёная — отправить, правая — выход.
 */
public final class TextActivity extends Activity {
    static final int MAX_BYTES = 512 * 1024;
    private static final int M_FONT = 1, M_CHARSET = 2, M_COLOR = 3, M_THEME = 4, M_TOP = 5, M_END = 6, M_SEND = 7;

    private TextPage view;
    private Store st;
    private final Handler h = new Handler();
    private HandlerThread worker;
    private Handler wh;
    private Uri uri;
    private byte[] bytes;
    private boolean truncated;
    private int gen, downCode = -1, charset;

    private final ContentObserver mouseObserver = new ContentObserver(new Handler()) {
        @Override
        public void onChange(boolean self) {
            MouseMode.removeSelf(TextActivity.this);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        MouseMode.removeSelf(this);
        super.onCreate(b);
        st = new Store(this);
        view = new TextPage(this);
        view.setFocusable(false);
        view.setFontScale(Store.FONT[st.font]);
        setContentView(view);
        applyTheme();
        worker = new HandlerThread("text");
        worker.start();
        wh = new Handler(worker.getLooper());
        uri = getIntent().getData();
        view.softLeft = "Меню";
        view.softRight = "Назад";
        if (uri == null) {
            view.status = "Нет файла";
            return;
        }
        view.name = displayName(uri);
        load();
    }

    @Override
    protected void onResume() {
        super.onResume();
        MouseMode.removeSelf(this);
        getContentResolver().registerContentObserver(MouseMode.URI, false, mouseObserver);
    }

    @Override
    protected void onPause() {
        super.onPause();
        getContentResolver().unregisterContentObserver(mouseObserver);
    }

    @Override
    protected void onDestroy() {
        worker.quit();
        super.onDestroy();
    }

    private void applyTheme() {
        ThemeColors t = ThemeColors.from(ThemeColors.SEEDS[st.seed], st.dark);
        view.t = t;
        Window w = getWindow();
        w.setStatusBarColor(t.surface);
        w.setNavigationBarColor(t.surface);
        w.getDecorView().setSystemUiVisibility(st.dark ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        view.invalidate();
    }

    private String displayName(Uri u) {
        if ("content".equals(u.getScheme())) {
            Cursor c = null;
            try {
                c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
                if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
            } catch (Exception ignored) {
            } finally {
                if (c != null) c.close();
            }
        }
        String s = u.getLastPathSegment();
        return s != null ? s : "Текст";
    }

    // ---------------- загрузка и разбиение ----------------

    private void load() {
        wh.post(new Runnable() {
            @Override
            public void run() {
                String err = null;
                InputStream in = null;
                try {
                    in = getContentResolver().openInputStream(uri);
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[16 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, Math.min(n, MAX_BYTES + 1 - out.size()));
                        if (out.size() > MAX_BYTES) break;
                    }
                    byte[] all = out.toByteArray();
                    truncated = all.length > MAX_BYTES;
                    if (truncated) { // обрезать по последнему переводу строки, чтобы не резать символ
                        int cut = MAX_BYTES;
                        for (int k = MAX_BYTES - 1; k > MAX_BYTES - 4096 && k > 0; k--) {
                            if (all[k] == '\n') { cut = k + 1; break; }
                        }
                        byte[] b = new byte[cut];
                        System.arraycopy(all, 0, b, 0, cut);
                        all = b;
                    }
                    bytes = all;
                } catch (Exception e) {
                    err = "Не удалось открыть файл";
                } catch (OutOfMemoryError e) {
                    err = "Файл слишком большой";
                } finally {
                    try { if (in != null) in.close(); } catch (Exception ignored) { }
                }
                final String fe = err;
                h.post(new Runnable() {
                    @Override
                    public void run() {
                        if (fe != null) {
                            view.status = fe;
                            view.invalidate();
                        } else {
                            decodeAndWrap(-1);
                            if (truncated) view.showSnack("Показаны первые " + Store.size(MAX_BYTES));
                        }
                    }
                });
            }
        });
    }

    private static String decode(byte[] b, int cs) {
        int off = 0;
        if (b.length >= 2 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xFE)
            return new String(b, 2, b.length - 2, Charset.forName("UTF-16LE"));
        if (b.length >= 2 && (b[0] & 0xFF) == 0xFE && (b[1] & 0xFF) == 0xFF)
            return new String(b, 2, b.length - 2, Charset.forName("UTF-16BE"));
        if (b.length >= 3 && (b[0] & 0xFF) == 0xEF && (b[1] & 0xFF) == 0xBB && (b[2] & 0xFF) == 0xBF) off = 3;
        if (cs == 0) {
            // строгий UTF-8; хвост до 3 байт может быть обрезанным символом — пробуем и без него
            for (int cut = 0; cut <= 3 && b.length - off - cut >= 0; cut++) {
                try {
                    return Charset.forName("UTF-8").newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                            .onUnmappableCharacter(CodingErrorAction.REPORT)
                            .decode(ByteBuffer.wrap(b, off, b.length - off - cut)).toString();
                } catch (CharacterCodingException ignored) {
                }
            }
            return new String(b, off, b.length - off, Charset.forName("windows-1251"));
        }
        return new String(b, off, b.length - off, Charset.forName(Store.CHARSET[cs]));
    }

    /** Декодировать и разбить по ширине в фоне; keepChar — символ, который оставить вверху экрана. */
    private void decodeAndWrap(final int keepChar) {
        if (bytes == null) return;
        if (view.getWidth() == 0) { // ещё не разложен
            view.post(new Runnable() {
                @Override
                public void run() {
                    decodeAndWrap(keepChar);
                }
            });
            return;
        }
        final int g = ++gen;
        final int cs = charset;
        final byte[] b = bytes;
        final TextPaint paint = view.wrapPaint();
        final float width = view.textWidth();
        final boolean redecode = view.body == null || keepChar < 0;
        final String old = view.body;
        wh.post(new Runnable() {
            @Override
            public void run() {
                String s = redecode ? decode(b, cs).replace("\r\n", "\n").replace('\r', '\n').replace("\t", "    ")
                        : old;
                final String body = s;
                int[] st = new int[1024], en = new int[1024];
                int n = 0, i = 0, len = s.length();
                while (i <= len && g == gen) {
                    int nl = s.indexOf('\n', i);
                    if (nl < 0) nl = len;
                    if (nl == i) {
                        if (n == st.length) { st = grow(st); en = grow(en); }
                        st[n] = i; en[n] = i; n++;
                    }
                    int p = i;
                    while (p < nl) {
                        int cnt = paint.breakText(s, p, nl, true, width, null);
                        if (cnt <= 0) cnt = 1;
                        int end = p + cnt;
                        if (end < nl) { // перенос по пробелу, если он есть в строке
                            int sp = s.lastIndexOf(' ', end - 1);
                            if (sp > p) end = sp + 1;
                        }
                        if (n == st.length) { st = grow(st); en = grow(en); }
                        st[n] = p; en[n] = end; n++;
                        p = end;
                    }
                    if (nl == len) break;
                    i = nl + 1;
                }
                final int[] fs = st, fe = en;
                final int fn = n;
                h.post(new Runnable() {
                    @Override
                    public void run() {
                        if (g != gen) return;
                        view.body = body;
                        view.starts = fs;
                        view.ends = fe;
                        view.lines = fn;
                        view.top = 0;
                        if (keepChar > 0) {
                            for (int k = 0; k < fn; k++) if (fs[k] <= keepChar) view.top = k; else break;
                        }
                        view.status = null;
                        refresh();
                    }
                });
            }
        });
    }

    private static int[] grow(int[] a) {
        int[] b = new int[a.length * 2];
        System.arraycopy(a, 0, b, 0, a.length);
        return b;
    }

    private void refresh() {
        view.softCenter = "";
        view.invalidate();
    }

    private int topChar() {
        return view.lines > 0 && view.top < view.lines ? view.starts[view.top] : 0;
    }

    // ---------------- клавиши ----------------

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        boolean first = e.getRepeatCount() == 0;
        if (first) downCode = code;
        if (view.sheet != null) return sheetKeyDown(code, e);
        int page = Math.max(1, view.visible() - 1);
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP: view.top--; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: view.top++; break;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_STAR: view.top -= page; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_POUND: view.top += page; break;
            case KeyEvent.KEYCODE_2: view.top = 0; break;
            case KeyEvent.KEYCODE_8: view.top = view.lines; break;
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_SOFT_LEFT:
            case KeyEvent.KEYCODE_SOFT_RIGHT:
            case KeyEvent.KEYCODE_CALL:
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                return true;
            default:
                return code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9 || super.onKeyDown(code, e);
        }
        view.clampTop();
        refresh();
        return true;
    }

    @Override
    public boolean onKeyUp(int code, KeyEvent e) {
        boolean act = code == downCode && !e.isCanceled();
        if (code == downCode) downCode = -1;
        switch (code) {
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_SOFT_RIGHT:
                if (act) {
                    if (view.sheet != null) view.sheet = null;
                    else finish();
                }
                break;
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_SOFT_LEFT:
                if (act) {
                    if (view.sheet != null) view.sheet = null;
                    else openMenu(-1);
                }
                break;
            case KeyEvent.KEYCODE_CALL:
                if (act && view.sheet == null) send();
                break;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                break;
            default:
                return super.onKeyUp(code, e);
        }
        refresh();
        return true;
    }

    private void send() {
        if (uri == null) return;
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(i, "Отправить"));
        } catch (ActivityNotFoundException e) {
            view.showSnack("Некуда отправить");
        }
    }

    private void openMenu(int selId) {
        int[] ids = {M_FONT, M_CHARSET, M_COLOR, M_THEME, M_TOP, M_END, M_SEND};
        BaseView.Sheet s = new BaseView.Sheet();
        s.title = "Меню";
        s.ids = ids;
        s.main = new String[ids.length];
        s.value = new String[ids.length];
        s.adjust = new boolean[ids.length];
        for (int k = 0; k < ids.length; k++) {
            if (ids[k] == selId) s.sel = k;
            s.adjust[k] = ids[k] <= M_THEME;
            switch (ids[k]) {
                case M_FONT: s.main[k] = "Шрифт"; s.value[k] = Math.round(Store.FONT[st.font] * 100) + " %"; break;
                case M_CHARSET: s.main[k] = "Кодировка"; s.value[k] = Store.CHARSET[charset]; break;
                case M_COLOR: s.main[k] = "Цвет"; s.value[k] = ThemeColors.SEED_NAMES[st.seed]; break;
                case M_THEME: s.main[k] = "Тема"; s.value[k] = st.dark ? "Тёмная" : "Светлая"; break;
                case M_TOP: s.main[k] = "В начало"; s.value[k] = "2"; break;
                case M_END: s.main[k] = "В конец"; s.value[k] = "8"; break;
                case M_SEND: s.main[k] = "Отправить"; break;
            }
        }
        view.sheet = s;
    }

    private boolean sheetKeyDown(int code, KeyEvent e) {
        BaseView.Sheet s = view.sheet;
        int n = s.size();
        boolean first = e.getRepeatCount() == 0;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                s.sel = (s.sel + (code == KeyEvent.KEYCODE_DPAD_UP ? n - 1 : 1)) % n;
                break;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (first) adjust(s.ids[s.sel], code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1);
                break;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (first) select(s.ids[s.sel]);
                break;
            default:
                if (first && code >= KeyEvent.KEYCODE_1 && code - KeyEvent.KEYCODE_1 < n) {
                    s.sel = code - KeyEvent.KEYCODE_1;
                    select(s.ids[s.sel]);
                }
        }
        refresh();
        return true;
    }

    private void select(int id) {
        switch (id) {
            case M_TOP: view.sheet = null; view.top = 0; break;
            case M_END: view.sheet = null; view.top = view.lines; view.clampTop(); break;
            case M_SEND: view.sheet = null; send(); break;
            default: adjust(id, 1);
        }
    }

    private void adjust(int id, int dir) {
        switch (id) {
            case M_FONT: {
                int f = Math.max(0, Math.min(Store.FONT.length - 1, st.font + dir));
                if (f == st.font) break;
                st.font = f;
                int keep = topChar();
                view.setFontScale(Store.FONT[st.font]);
                decodeAndWrap(Math.max(1, keep));
                break;
            }
            case M_CHARSET:
                charset = (charset + dir + Store.CHARSET.length) % Store.CHARSET.length;
                decodeAndWrap(-1);
                break;
            case M_COLOR:
                st.seed = (st.seed + dir + ThemeColors.SEEDS.length) % ThemeColors.SEEDS.length;
                applyTheme();
                break;
            case M_THEME:
                st.dark = !st.dark;
                applyTheme();
                break;
            default:
                return;
        }
        st.save();
        openMenu(id);
    }
}
