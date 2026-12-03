package io.github.keyfiles;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.text.Editable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Файловый менеджер для кнопочного CT07.
 * ↑/↓ — курсор, OK/→ — открыть, ←/правая — вверх, левая — меню, долгое OK — действия с файлом,
 * 0 — отметить, зелёная — отправить, * / # — страница, 1 — «Места».
 */
public class FilesActivity extends Activity {
    private static final int SHEET_MENU = 1, SHEET_CTX = 2, SHEET_CONFIRM = 3, SHEET_INFO = 4, SHEET_OPENAS = 5,
            SHEET_STORAGE = 6;
    private static final int M_PASTE = 1, M_ACTIONS = 2, M_NEWDIR = 3, M_MARKALL = 4, M_UNMARK = 5, M_SORT = 6,
            M_HIDDEN = 7, M_PLACES = 8, M_COLOR = 9, M_THEME = 10, M_FONT = 11, M_EXIT = 12, M_CLEARCLIP = 13,
            M_STORAGE = 14;
    private static final int C_OPEN = 20, C_OPENAS = 21, C_SEND = 22, C_COPY = 23, C_CUT = 24, C_RENAME = 25,
            C_DELETE = 26, C_INFO = 27, C_MARK = 28;
    private static final int OA_TEXT = 40, OA_IMAGE = 41, OA_AUDIO = 42, OA_VIDEO = 43, OA_ANY = 44;
    private static final int IN_RENAME = 1, IN_NEWDIR = 2;

    private FilesView view;
    private FrameLayout root;
    private Store st;
    private final Handler h = new Handler();
    private HandlerThread worker;
    private Handler wh;

    private File dir; // null — экран «Места»
    private final List<File> clip = new ArrayList<>();
    private boolean clipMove;
    private List<File> targets = new ArrayList<>();
    private int gen;
    private boolean pick;
    private String want;
    private int downCode = -1;
    private boolean okMain;

    private EditText edit;
    private int inputMode;
    private File inputFile;
    private int inputDown = -1;
    private boolean inputCancel;
    private Fs.Progress infoJob;

    private final ContentObserver mouseObserver = new ContentObserver(new Handler()) {
        @Override
        public void onChange(boolean self) {
            MouseMode.removeSelf(FilesActivity.this);
        }
    };

    private final Runnable progressTick = new Runnable() {
        @Override
        public void run() {
            if (view.progress == null) return;
            view.invalidate();
            h.postDelayed(this, 200);
        }
    };

    /** PickActivity — тот же экран в режиме выбора файла для другого приложения. */
    boolean pickMode() {
        return false;
    }

    @Override
    protected void onCreate(Bundle b) {
        MouseMode.removeSelf(this);
        super.onCreate(b);
        st = new Store(this);
        pick = pickMode();
        if (pick) {
            want = getIntent().getType();
            if (want != null && want.equals("*/*")) want = null;
        }
        view = new FilesView(this);
        view.setFocusable(false); // все клавиши приходят в onKeyDown активити
        view.setFontScale(Store.FONT[st.font]);
        root = new FrameLayout(this);
        root.setFocusable(true);
        root.setFocusableInTouchMode(true);
        root.addView(view);
        setContentView(root);
        worker = new HandlerThread("files");
        worker.start();
        wh = new Handler(worker.getLooper());
        applyTheme();
        onSd = detectExtOnSd();
        File start = st.lastDir != null ? new File(st.lastDir) : null;
        if (start == null || !start.isDirectory()) start = Environment.getExternalStorageDirectory();
        dir = start;
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        MouseMode.removeSelf(this);
        getContentResolver().registerContentObserver(MouseMode.URI, false, mouseObserver);
        onSd = detectExtOnSd();
        if (!hasStorage()) {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
        }
        if (view.progress == null && edit == null) reload(null);
    }

    @Override
    protected void onPause() {
        super.onPause();
        getContentResolver().unregisterContentObserver(mouseObserver);
        if (!pick) {
            st.lastDir = dir == null ? null : dir.getPath();
            st.save();
        }
    }

    @Override
    protected void onDestroy() {
        worker.quitSafely(); // текущая операция доработает до конца
        super.onDestroy();
    }

    private boolean hasStorage() {
        return checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        reload(null);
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

    // ---------------- места и навигация ----------------

    private static File extRoot() {
        return Environment.getExternalStorageDirectory();
    }

    /** Корни съёмных носителей (если SD не отформатирована как внутренняя). */
    private List<File> removable() {
        List<File> out = new ArrayList<>();
        File[] dirs = getExternalFilesDirs(null);
        for (int k = 1; dirs != null && k < dirs.length; k++) {
            if (dirs[k] == null) continue;
            String p = dirs[k].getPath();
            int i = p.indexOf("/Android/data/");
            if (i > 0) out.add(new File(p.substring(0, i)));
        }
        return out;
    }

    /**
     * Основное хранилище лежит не на /data, а на SD-карте, отформатированной как внутренняя память.
     * FUSE-демон sdcard отдаёт statfs своего тома, поэтому размеры /data и /sdcard тогда различаются.
     * Считается в onCreate/onResume: statfs на каждую перерисовку не нужен.
     */
    private boolean onSd;

    private static boolean detectExtOnSd() {
        long ext = Fs.total(extRoot());
        return ext > 0 && ext != Fs.total(Environment.getDataDirectory());
    }

    private boolean extOnSd() {
        return onSd;
    }

    private String extName() {
        return onSd ? "SD-карта" : "Память телефона";
    }

    private boolean isRoot(File f) {
        if (f.equals(extRoot()) || f.getPath().equals("/")) return true;
        for (File r : removable()) if (f.equals(r)) return true;
        File p = f.getParentFile();
        return p == null || p.listFiles() == null;
    }

    private String label(File f) {
        if (f.equals(extRoot())) return extName();
        if (f.getPath().equals("/")) return "Корень системы";
        for (File r : removable()) if (f.equals(r)) return "SD-карта";
        return f.getName();
    }

    private String shownPath(File f) {
        String p = f.getPath(), e = extRoot().getPath();
        String name = extOnSd() ? "SD-карта" : "Память";
        if (p.equals(e)) return name;
        if (p.startsWith(e + "/")) return name + p.substring(e.length());
        return p;
    }

    private List<Fs.Entry> places() {
        List<Fs.Entry> l = new ArrayList<>();
        File ext = extRoot();
        addPlace(l, ext, onSd ? "SD-карта" : "Память телефона", space(ext)).used = used(ext);
        if (onSd) {
            // настоящая внутренняя память (/data) — открыть нельзя, по OK показывается панель «Память»
            File data = Environment.getDataDirectory();
            Fs.Entry e = addPlace(l, data, "Внутренняя память", space(data));
            e.used = used(data);
            e.storage = true;
        }
        String[][] std = {{Environment.DIRECTORY_DOWNLOADS, "Загрузки"}, {Environment.DIRECTORY_DCIM, "Камера"},
                {Environment.DIRECTORY_PICTURES, "Изображения"}, {Environment.DIRECTORY_MUSIC, "Музыка"},
                {"Recordings", "Записи диктофона"}, {Environment.DIRECTORY_MOVIES, "Видео"}};
        for (String[] s : std) {
            File f = new File(ext, s[0]);
            if (!f.isDirectory()) continue;
            String[] kids = f.list();
            addPlace(l, f, s[1], kids == null ? "" : Store.items(kids.length));
        }
        for (File r : removable()) addPlace(l, r, "SD-карта", space(r)).used = used(r);
        addPlace(l, new File("/"), "Корень системы", "Только чтение");
        return l;
    }

    private static String space(File f) {
        return "Свободно " + Store.sizeOf(Fs.usable(f), Fs.total(f));
    }

    private static float used(File f) {
        long t = Fs.total(f);
        return t > 0 ? Math.max(0f, Math.min(1f, 1f - Fs.usable(f) / (float) t)) : -1;
    }

    private static Fs.Entry addPlace(List<Fs.Entry> l, File f, String name, String sub) {
        Fs.Entry e = new Fs.Entry();
        e.file = f;
        e.name = name;
        e.sub = sub;
        e.dir = true;
        e.place = true;
        l.add(e);
        return e;
    }

    private void enter(File f) {
        dir = f;
        view.marked.clear();
        view.items = new ArrayList<>();
        view.sel = 0;
        reload(null);
    }

    private void showPlaces(File select) {
        dir = null;
        view.marked.clear();
        view.items = places();
        view.sel = 0;
        for (int k = 0; select != null && k < view.items.size(); k++) {
            if (view.items.get(k).file.equals(select)) view.sel = k;
        }
        view.loading = false;
        refresh();
    }

    private void up() {
        if (dir == null) {
            if (pick) setResult(RESULT_CANCELED);
            finish();
            return;
        }
        if (isRoot(dir)) {
            showPlaces(dir);
            return;
        }
        String from = dir.getName();
        dir = dir.getParentFile();
        view.marked.clear();
        view.items = new ArrayList<>();
        reload(from);
    }

    /** Перечитать текущую папку; select — имя, которое выделить (иначе остаётся прежнее). */
    private void reload(final String select) {
        if (dir == null) {
            Fs.Entry cur = view.current();
            showPlaces(cur != null ? cur.file : null);
            return;
        }
        final int g = ++gen;
        final File d = dir;
        final boolean hidden = st.hidden;
        final int sort = st.sort;
        final String wanted = want;
        Fs.Entry cur = view.current();
        final String keep = select != null ? select : cur != null ? cur.name : null;
        final int keepIdx = view.sel;
        view.loading = true;
        refresh();
        wh.post(new Runnable() {
            @Override
            public void run() {
                final List<Fs.Entry> l = Fs.list(d, hidden, sort, wanted);
                if (l != null) {
                    for (Fs.Entry e : l) {
                        e.sub = e.dir ? (e.count >= 0 ? Store.items(e.count) + "  ·  " : "") + Store.date(e.time)
                                : Store.size(e.size) + "  ·  " + Store.date(e.time);
                    }
                }
                h.post(new Runnable() {
                    @Override
                    public void run() {
                        if (g != gen) return;
                        // пока папка читалась, курсор могли сдвинуть — тогда держим новое выделение
                        Fs.Entry now = view.current();
                        String target = select != null ? select : now != null ? now.name : keep;
                        int targetIdx = now != null ? view.sel : keepIdx;
                        view.loading = false;
                        if (l == null) {
                            view.items = new ArrayList<>();
                            view.empty = hasStorage() ? "Нет доступа к папке" : "Нет доступа к памяти";
                        } else {
                            view.items = l;
                            view.empty = pick && want != null ? "Нет подходящих файлов" : "Папка пуста";
                        }
                        view.sel = Math.min(targetIdx, Math.max(0, view.items.size() - 1));
                        for (int k = 0; target != null && k < view.items.size(); k++) {
                            if (view.items.get(k).name.equals(target)) { view.sel = k; break; }
                        }
                        // отметки — только для того, что ещё есть
                        List<String> drop = new ArrayList<>();
                        for (String m : view.marked) {
                            boolean found = false;
                            for (Fs.Entry e : view.items) if (e.name.equals(m)) { found = true; break; }
                            if (!found) drop.add(m);
                        }
                        view.marked.removeAll(drop);
                        refresh();
                    }
                });
            }
        });
    }

    private boolean writable() {
        return dir != null && dir.canWrite();
    }

    /** Подписи и состояние экрана. */
    private void refresh() {
        FilesView v = view;
        Fs.Entry cur = v.current();
        int n = v.items.size();
        if (dir == null) {
            v.title = pick ? "Выбор файла" : "Места";
            v.pathLine = pick ? "Выберите папку" : "Файлы";
            v.chip = clip.isEmpty() ? null : "Буфер " + clip.size();
        } else {
            v.title = label(dir);
            v.pathLine = shownPath(dir);
            if (!v.marked.isEmpty()) v.chip = "✓ " + v.marked.size();
            else if (!clip.isEmpty()) v.chip = (clipMove ? "Вырезано " : "Буфер ") + clip.size();
            else if (pick) v.chip = "Выбор";
            else v.chip = n > 0 ? (v.sel + 1) + "/" + n : null;
        }
        if (v.progress != null) {
            v.softLeft = "";
            v.softCenter = "";
            v.softRight = "Отмена";
        } else if (edit != null) {
            v.softLeft = "Готово";
            v.softCenter = "OK";
            v.softRight = edit.length() > 0 ? "Стереть" : "Отмена";
        } else {
            v.softLeft = "Меню";
            v.softCenter = cur == null ? "" : cur.storage ? "Подробно" : cur.dir ? "Открыть" : pick ? "Выбрать" : "Открыть";
            v.softRight = dir == null ? (pick ? "Отмена" : "Выход") : "Назад";
        }
        v.invalidate();
    }

    // ---------------- открытие, выбор, отправка ----------------

    private void open(Fs.Entry e) {
        if (e.storage) {
            openStorage();
            return;
        }
        if (e.dir) {
            if (e.file.listFiles() == null && !e.place) {
                view.showSnack("Нет доступа к папке");
                return;
            }
            enter(e.file);
            return;
        }
        if (pick) {
            deliver(e.file);
            return;
        }
        if (e.type == Store.T_TEXT) {
            openText(e.file);
            return;
        }
        String m = Store.mime(e.name);
        if (m == null || !viewAs(e.file, m, false)) openAsMenu();
    }

    private void openText(File f) {
        startActivity(new Intent(this, TextActivity.class).setData(Uri.fromFile(f)));
    }

    private boolean viewAs(File f, String mime, boolean complain) {
        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.fromFile(f), mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (i.resolveActivity(getPackageManager()) == null) {
            if (complain) view.showSnack("Нечем открыть");
            return false;
        }
        try {
            startActivity(i);
            return true;
        } catch (ActivityNotFoundException | SecurityException ex) {
            if (complain) view.showSnack("Не удалось открыть");
            return false;
        }
    }

    private void deliver(File f) {
        setResult(RESULT_OK, new Intent().setData(Uri.fromFile(f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        finish();
    }

    private void send(List<File> fs) {
        ArrayList<Uri> uris = new ArrayList<>();
        String type = null;
        for (File f : fs) {
            if (f.isDirectory()) continue;
            uris.add(Uri.fromFile(f));
            String m = Store.mime(f.getName());
            if (m == null) m = "application/octet-stream";
            if (type == null) type = m;
            else if (!type.equals(m)) {
                String a = type.substring(0, type.indexOf('/')), b = m.substring(0, m.indexOf('/'));
                type = a.equals(b) ? a + "/*" : "*/*";
            }
        }
        if (uris.isEmpty()) {
            view.showSnack("Папку отправить нельзя");
            return;
        }
        Intent i;
        if (uris.size() == 1) {
            i = new Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uris.get(0));
        } else {
            i = new Intent(Intent.ACTION_SEND_MULTIPLE).setType(type).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        }
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(i, "Отправить"));
        } catch (ActivityNotFoundException e) {
            view.showSnack("Некуда отправить");
        }
    }

    // ---------------- операции ----------------

    /** Отмеченные, а если ничего не отмечено — текущий. */
    private List<File> pickTargets() {
        List<File> l = new ArrayList<>();
        if (!view.marked.isEmpty()) {
            for (Fs.Entry e : view.items) if (view.marked.contains(e.name)) l.add(e.file);
        } else {
            Fs.Entry e = view.current();
            if (e != null && !e.place) l.add(e.file);
        }
        return l;
    }

    private void toClip(List<File> fs, boolean move) {
        clip.clear();
        clip.addAll(fs);
        clipMove = move;
        view.marked.clear();
        view.showSnack((move ? "Вырезано: " : "Скопировано: ") + Store.items(fs.size()) + " — Меню → Вставить");
    }

    private void paste() {
        if (clip.isEmpty() || dir == null) return;
        if (!writable()) {
            view.showSnack("Сюда нельзя записать");
            return;
        }
        final List<File> src = new ArrayList<>(clip);
        final boolean move = clipMove;
        final File dest = dir;
        final Fs.Progress p = new Fs.Progress(move ? "Перемещение" : "Копирование");
        runOp(p, new Runnable() {
            @Override
            public void run() {
                Fs.copy(src, dest, move, p);
            }
        }, move);
    }

    private void delete(final List<File> fs) {
        final Fs.Progress p = new Fs.Progress("Удаление");
        runOp(p, new Runnable() {
            @Override
            public void run() {
                Fs.delete(fs, p);
            }
        }, false);
    }

    private void runOp(final Fs.Progress p, final Runnable work, final boolean clearClip) {
        view.progress = p;
        view.sheet = null;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        h.postDelayed(progressTick, 200);
        refresh();
        wh.post(new Runnable() {
            @Override
            public void run() {
                work.run();
                Fs.updateMedia(FilesActivity.this, p.gone, p.added);
                h.post(new Runnable() {
                    @Override
                    public void run() {
                        opDone(p, clearClip);
                    }
                });
            }
        });
    }

    private void opDone(Fs.Progress p, boolean clearClip) {
        view.progress = null;
        h.removeCallbacks(progressTick);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        view.marked.clear();
        if (clearClip && p.error == null && !p.cancel) clip.clear();
        String msg;
        if (p.error != null) msg = p.error;
        else if (p.cancel) msg = "Отменено";
        else if (p.errors > 0) msg = "Готово, ошибок: " + p.errors;
        else msg = "Готово";
        view.showSnack(msg);
        reload(p.last != null && dir != null && dir.equals(p.last.getParentFile()) ? p.last.getName() : null);
    }

    // ---------------- ввод имени ----------------

    private void openInput(int mode, File f) {
        inputMode = mode;
        inputFile = f;
        inputDown = -1;
        view.sheet = null;
        view.inputTitle = mode == IN_RENAME ? "Переименовать" : "Новая папка";
        ThemeColors t = view.t;
        edit = new EditText(this);
        edit.setSingleLine(true);
        edit.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI
                | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_PX, 16 * view.sp);
        edit.setTextColor(t.onSurface);
        edit.setHighlightColor(ThemeColors.withAlpha(t.primary, 0x60));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(t.surfaceContainerHighest);
        bg.setCornerRadius(10 * view.d);
        bg.setStroke(Math.max(1, Math.round(2 * view.d)), t.primary);
        edit.setBackground(bg);
        int pad = Math.round(8 * view.d);
        edit.setPadding(pad, pad / 2, pad, pad / 2);
        String init = mode == IN_RENAME ? f.getName() : "Новая папка";
        edit.setText(init);
        int dot = init.lastIndexOf('.');
        if (mode == IN_RENAME && dot > 0 && !f.isDirectory()) edit.setSelection(0, dot);
        else edit.selectAll();
        edit.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView tv, int action, KeyEvent e) {
                if (action == EditorInfo.IME_ACTION_DONE) {
                    confirmInput();
                    return true;
                }
                return false;
            }
        });
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        lp.topMargin = Math.round(view.inputCardTop() + view.inputTitleH());
        lp.leftMargin = lp.rightMargin = Math.round(20 * view.d);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
        root.addView(edit, lp);
        edit.requestFocus();
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(edit, 0);
        refresh();
    }

    private void closeInput() {
        if (edit == null) return;
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        imm.hideSoftInputFromWindow(edit.getWindowToken(), 0);
        // T9-клавиатура CT07 иначе продолжает считать поле активным и перехватывает OK/D-pad
        edit.setInputType(InputType.TYPE_NULL);
        imm.restartInput(edit);
        edit.clearFocus();
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
        root.removeView(edit);
        // фокус — на контейнер без текстового ввода, иначе IME остаётся привязан и всплывает от цифр
        root.requestFocus();
        imm.restartInput(root);
        imm.hideSoftInputFromWindow(root.getWindowToken(), 0);
        edit = null;
        view.inputTitle = null;
        refresh();
    }

    private void confirmInput() {
        if (edit == null) return;
        final String name = edit.getText().toString().trim();
        if (!Fs.validName(name)) {
            view.showSnack("Недопустимое имя");
            return;
        }
        if (inputMode == IN_NEWDIR) {
            File f = new File(dir, name);
            if (f.exists()) { view.showSnack("Такое имя уже есть"); return; }
            closeInput();
            if (f.mkdir()) reload(name);
            else view.showSnack("Не удалось создать папку");
            return;
        }
        final File from = inputFile;
        if (name.equals(from.getName())) { closeInput(); return; }
        File to = new File(from.getParentFile(), name);
        // смена только регистра на FAT/FUSE: exists() вернёт true для того же файла
        if (to.exists() && !name.equalsIgnoreCase(from.getName())) { view.showSnack("Такое имя уже есть"); return; }
        closeInput();
        wh.post(new Runnable() {
            @Override
            public void run() {
                final Fs.Progress p = new Fs.Progress("");
                final File res = Fs.rename(from, name, p);
                Fs.updateMedia(FilesActivity.this, p.gone, p.added);
                h.post(new Runnable() {
                    @Override
                    public void run() {
                        if (res == null) view.showSnack("Не удалось переименовать");
                        view.marked.remove(from.getName());
                        if (clip.remove(from) && res != null) clip.add(res);
                        reload(res != null ? res.getName() : null);
                    }
                });
            }
        });
    }

    private void backspace() {
        Editable t = edit.getText();
        int s = edit.getSelectionStart(), e = edit.getSelectionEnd();
        if (s < 0) s = e = t.length();
        if (s != e) t.delete(Math.min(s, e), Math.max(s, e));
        else if (s > 0) t.delete(s - 1, s);
    }

    /** Ввод: T9-клавиатура получает клавиши раньше нас; сюда доходит то, что она не взяла. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (edit == null) return super.dispatchKeyEvent(e);
        int code = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_SOFT_LEFT:
                if (down && e.getRepeatCount() == 0) inputDown = code;
                else if (!down && inputDown == code) confirmInput(); // нажатие началось уже в поле ввода
                return true;
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_SOFT_RIGHT:
                if (down) {
                    if (e.getRepeatCount() == 0) {
                        inputDown = code;
                        inputCancel = edit.length() == 0;
                    }
                    if (!inputCancel) backspace();
                    refresh();
                } else if (inputDown == code && inputCancel) {
                    closeInput();
                }
                return true;
            case KeyEvent.KEYCODE_CALL:
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                return true;
        }
        boolean r = super.dispatchKeyEvent(e);
        refresh();
        return r;
    }

    // ---------------- клавиши ----------------

    private static boolean isDigit(int code) {
        return code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9;
    }

    private boolean isOk(int code) {
        return code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER;
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        boolean first = e.getRepeatCount() == 0;
        if (first) { downCode = code; okMain = false; }
        boolean handled;
        if (view.progress != null) handled = true;
        else if (view.sheet != null) handled = sheetKeyDown(code, e);
        else handled = listKeyDown(code, e);
        if (handled) refresh();
        return handled || super.onKeyDown(code, e);
    }

    private boolean commonDown(int code, KeyEvent e) {
        switch (code) {
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_SOFT_RIGHT:
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_SOFT_LEFT:
            case KeyEvent.KEYCODE_CALL:
                if (e.getRepeatCount() == 0) e.startTracking();
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (e.getRepeatCount() == 0) { okMain = true; e.startTracking(); }
                return true;
        }
        return isDigit(code) || code == KeyEvent.KEYCODE_STAR || code == KeyEvent.KEYCODE_POUND;
    }

    private boolean listKeyDown(int code, KeyEvent e) {
        int n = view.items.size();
        boolean first = e.getRepeatCount() == 0;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP:
                if (n > 0) view.sel = first ? (view.sel + n - 1) % n : Math.max(0, view.sel - 1);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (n > 0) view.sel = first ? (view.sel + 1) % n : Math.min(n - 1, view.sel + 1);
                return true;
            case KeyEvent.KEYCODE_STAR:
                if (n > 0) view.sel = Math.max(0, view.sel - view.pageRows());
                return true;
            case KeyEvent.KEYCODE_POUND:
                if (n > 0) view.sel = Math.min(n - 1, view.sel + view.pageRows());
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (first) up();
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT: {
                Fs.Entry cur = view.current();
                if (first && cur != null && cur.dir) open(cur);
                return true;
            }
            case KeyEvent.KEYCODE_0: {
                Fs.Entry cur = view.current();
                if (cur != null && !cur.place && !pick) {
                    if (!view.marked.remove(cur.name)) view.marked.add(cur.name);
                    if (view.sel < n - 1) view.sel++;
                }
                return true;
            }
            case KeyEvent.KEYCODE_1:
                if (first && dir != null) showPlaces(dir);
                return true;
        }
        return commonDown(code, e);
    }

    @Override
    public boolean onKeyLongPress(int code, KeyEvent e) {
        if (view.sheet == null && view.progress == null && okMain && isOk(code)) {
            okMain = false;
            if (dir != null && !pick && view.current() != null) openCtx();
            refresh();
        }
        return true;
    }

    @Override
    public boolean onKeyUp(int code, KeyEvent e) {
        boolean mine = code == downCode; // нажатие началось у нас, а не в другом окне
        if (mine) downCode = -1;
        boolean longPress = e.isCanceled() || (e.getFlags() & KeyEvent.FLAG_CANCELED_LONG_PRESS) != 0;
        boolean act = mine && !longPress;
        switch (code) {
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_SOFT_RIGHT:
                if (act) back();
                break;
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_SOFT_LEFT:
                if (act && view.progress == null) left();
                break;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (act && okMain && view.sheet == null && view.progress == null) {
                    Fs.Entry cur = view.current();
                    if (cur != null) open(cur);
                }
                okMain = false;
                break;
            case KeyEvent.KEYCODE_CALL:
                if (act && view.sheet == null && view.progress == null && dir != null && !pick) {
                    List<File> l = pickTargets();
                    if (!l.isEmpty()) send(l);
                }
                break; // иначе PhoneWindow откроет звонилку
            default:
                return super.onKeyUp(code, e);
        }
        refresh();
        return true;
    }

    private void back() {
        if (view.progress != null) {
            view.progress.cancel = true;
            return;
        }
        if (view.sheet != null) {
            closeSheet();
            return;
        }
        if (!view.marked.isEmpty()) {
            view.marked.clear();
            return;
        }
        up();
    }

    private void left() {
        if (view.sheet != null) {
            closeSheet();
            return;
        }
        openMenu(-1);
    }

    private void closeSheet() {
        if (infoJob != null) infoJob.cancel = true;
        infoJob = null;
        view.sheet = null;
    }

    // ---------------- панели ----------------

    private BaseView.Sheet sheet(int kind, String title, List<Integer> ids, int selId) {
        BaseView.Sheet s = new BaseView.Sheet();
        s.kind = kind;
        s.title = title;
        int n = ids.size();
        s.ids = new int[n];
        s.main = new String[n];
        s.value = new String[n];
        s.adjust = new boolean[n];
        for (int k = 0; k < n; k++) {
            int id = ids.get(k);
            s.ids[k] = id;
            if (id == selId) s.sel = k;
            s.adjust[k] = id == M_SORT || id == M_HIDDEN || id == M_COLOR || id == M_THEME || id == M_FONT;
            switch (id) {
                case M_PASTE: s.main[k] = clipMove ? "Переместить сюда" : "Вставить сюда"; s.value[k] = String.valueOf(clip.size()); break;
                case M_CLEARCLIP: s.main[k] = "Очистить буфер"; break;
                case M_ACTIONS: s.main[k] = "Действия с отмеченными"; s.value[k] = String.valueOf(view.marked.size()); break;
                case M_NEWDIR: s.main[k] = "Новая папка"; break;
                case M_MARKALL: s.main[k] = "Отметить все"; break;
                case M_UNMARK: s.main[k] = "Снять отметки"; break;
                case M_SORT: s.main[k] = "Сортировка"; s.value[k] = Store.SORT[st.sort]; break;
                case M_HIDDEN: s.main[k] = "Скрытые файлы"; s.value[k] = st.hidden ? "Показ." : "Скрыты"; break;
                case M_PLACES: s.main[k] = "Места"; break;
                case M_STORAGE: s.main[k] = "Память"; break;
                case M_COLOR: s.main[k] = "Цвет"; s.value[k] = ThemeColors.SEED_NAMES[st.seed]; break;
                case M_THEME: s.main[k] = "Тема"; s.value[k] = st.dark ? "Тёмная" : "Светлая"; break;
                case M_FONT: s.main[k] = "Шрифт"; s.value[k] = Math.round(Store.FONT[st.font] * 100) + " %"; break;
                case M_EXIT: s.main[k] = "Выход"; break;
                case C_OPEN: s.main[k] = "Открыть"; break;
                case C_OPENAS: s.main[k] = "Открыть как…"; break;
                case C_SEND: s.main[k] = "Отправить"; break;
                case C_COPY: s.main[k] = "Копировать"; break;
                case C_CUT: s.main[k] = "Вырезать"; break;
                case C_RENAME: s.main[k] = "Переименовать"; break;
                case C_DELETE: s.main[k] = "Удалить"; break;
                case C_INFO: s.main[k] = "Свойства"; break;
                case C_MARK: s.main[k] = view.marked.isEmpty() ? "Отметить" : "Снять отметки"; break;
                case OA_TEXT: s.main[k] = "Текст"; break;
                case OA_IMAGE: s.main[k] = "Изображение"; break;
                case OA_AUDIO: s.main[k] = "Аудио"; break;
                case OA_VIDEO: s.main[k] = "Видео"; break;
                case OA_ANY: s.main[k] = "Другое приложение"; break;
            }
        }
        return s;
    }

    private void openMenu(int selId) {
        List<Integer> ids = new ArrayList<>();
        if (dir != null && !pick) {
            if (!clip.isEmpty() && writable()) ids.add(M_PASTE);
            if (!view.marked.isEmpty()) ids.add(M_ACTIONS);
            if (writable()) ids.add(M_NEWDIR);
            if (!view.items.isEmpty()) ids.add(view.marked.isEmpty() ? M_MARKALL : M_UNMARK);
            if (!clip.isEmpty()) ids.add(M_CLEARCLIP);
        }
        ids.add(M_SORT);
        ids.add(M_HIDDEN);
        if (dir != null) ids.add(M_PLACES);
        ids.add(M_STORAGE);
        ids.add(M_COLOR);
        ids.add(M_THEME);
        ids.add(M_FONT);
        ids.add(M_EXIT);
        view.sheet = sheet(SHEET_MENU, "Меню", ids, selId);
    }

    private void openCtx() {
        targets = pickTargets();
        if (targets.isEmpty()) return;
        boolean one = targets.size() == 1;
        File f = targets.get(0);
        boolean w = writable();
        List<Integer> ids = new ArrayList<>();
        if (one) {
            ids.add(C_OPEN);
            if (!f.isDirectory()) ids.add(C_OPENAS);
        }
        if (!one || !f.isDirectory()) ids.add(C_SEND);
        ids.add(C_COPY);
        if (w) ids.add(C_CUT);
        if (one && w) ids.add(C_RENAME);
        if (w) ids.add(C_DELETE);
        ids.add(C_INFO);
        ids.add(C_MARK);
        view.sheet = sheet(SHEET_CTX, one ? f.getName() : "Отмечено: " + Store.items(targets.size()), ids, -1);
    }

    private void openAsMenu() {
        Fs.Entry e = view.current();
        if (e == null || e.dir) return;
        targets = new ArrayList<>();
        targets.add(e.file);
        List<Integer> ids = new ArrayList<>();
        ids.add(OA_TEXT);
        ids.add(OA_IMAGE);
        ids.add(OA_AUDIO);
        ids.add(OA_VIDEO);
        ids.add(OA_ANY);
        view.sheet = sheet(SHEET_OPENAS, "Открыть как", ids, -1);
    }

    private void openConfirm() {
        BaseView.Sheet s = new BaseView.Sheet();
        s.kind = SHEET_CONFIRM;
        s.title = targets.size() == 1 ? "Удалить «" + targets.get(0).getName() + "»?"
                : "Удалить " + Store.items(targets.size()) + "?";
        s.main = new String[]{"Удалить", "Отмена"};
        s.sel = 1;
        view.sheet = s;
    }

    private void openInfo() {
        final List<File> fs = new ArrayList<>(targets);
        final BaseView.Sheet s = new BaseView.Sheet();
        s.kind = SHEET_INFO;
        s.info = true;
        boolean one = fs.size() == 1;
        final File f = fs.get(0);
        final boolean hasDir;
        if (one) {
            s.title = f.getName();
            hasDir = f.isDirectory();
            int type = hasDir ? Store.T_DIR : Store.type(f.getName());
            if (hasDir) {
                s.main = new String[]{"Тип", "Размер", "Содержит", "Изменён", "Где"};
                s.value = new String[]{"Папка", "…", "…", Store.fullDate(f.lastModified()), shownPath(f.getParentFile())};
            } else {
                String m = Store.mime(f.getName());
                s.main = new String[]{"Тип", "Размер", "Изменён", "Где", "MIME"};
                s.value = new String[]{Store.typeName(type, f.getName()), Store.size(f.length()),
                        Store.fullDate(f.lastModified()), shownPath(f.getParentFile()), m == null ? "—" : m};
            }
        } else {
            s.title = "Отмечено: " + Store.items(fs.size());
            hasDir = true;
            s.main = new String[]{"Размер", "Содержит", "Где"};
            s.value = new String[]{"…", "…", shownPath(f.getParentFile())};
        }
        view.sheet = s;
        if (!hasDir) return;
        final Fs.Progress job = new Fs.Progress("");
        infoJob = job;
        wh.post(new Runnable() {
            @Override
            public void run() {
                final long[] tot = new long[3];
                for (File x : fs) {
                    long[] m = Fs.measure(x, job);
                    tot[0] += m[0];
                    tot[1] += m[1];
                    tot[2] += m[2];
                }
                h.post(new Runnable() {
                    @Override
                    public void run() {
                        if (job.cancel || view.sheet != s) return;
                        long dirs = tot[2];
                        for (File x : fs) if (x.isDirectory()) dirs--; // сами выбранные папки не считаем
                        String has = Store.files((int) tot[1]) + ", " + dirs + " " + Store.plural((int) dirs, "папка", "папки", "папок");
                        int si = s.main[0].equals("Тип") ? 1 : 0;
                        s.value[si] = Store.size(tot[0]);
                        s.value[si + 1] = has;
                        view.invalidate();
                    }
                });
            }
        });
    }

    /** Панель «Память»: свободно / всего во внутренней памяти и на картах. */
    private void openStorage() {
        List<String> main = new ArrayList<>(), value = new ArrayList<>();
        File data = Environment.getDataDirectory();
        main.add("Внутренняя");
        value.add(Store.sizeOf(Fs.usable(data), Fs.total(data)));
        List<File> cards = new ArrayList<>();
        if (extOnSd()) cards.add(extRoot());
        cards.addAll(removable());
        for (int k = 0; k < cards.size(); k++) {
            File f = cards.get(k);
            main.add(cards.size() > 1 ? "SD-карта " + (k + 1) : "SD-карта");
            value.add(Store.sizeOf(Fs.usable(f), Fs.total(f)));
        }
        if (cards.isEmpty()) {
            main.add("SD-карта");
            value.add("нет");
        }
        BaseView.Sheet s = new BaseView.Sheet();
        s.kind = SHEET_STORAGE;
        s.info = true;
        s.title = "Свободно из всего";
        s.main = main.toArray(new String[0]);
        s.value = value.toArray(new String[0]);
        view.sheet = s;
    }

    private boolean sheetKeyDown(int code, KeyEvent e) {
        BaseView.Sheet s = view.sheet;
        int n = s.size();
        boolean first = e.getRepeatCount() == 0;
        if (s.info) {
            if (isOk(code)) {
                if (first) closeSheet(); // okMain не ставим, чтобы отпускание OK не открыло файл
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) return true;
            return commonDown(code, e) || true;
        }
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (n > 0) s.sel = (s.sel + (code == KeyEvent.KEYCODE_DPAD_UP ? n - 1 : 1)) % n;
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (s.kind == SHEET_MENU && first) adjust(s.ids[s.sel], code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1);
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (first && n > 0) select(s);
                return true;
        }
        if (isDigit(code) && first && code != KeyEvent.KEYCODE_0 && code - KeyEvent.KEYCODE_1 < n) {
            s.sel = code - KeyEvent.KEYCODE_1; // цифра = номер пункта
            select(s);
            return true;
        }
        return commonDown(code, e) || true;
    }

    private void select(BaseView.Sheet s) {
        if (s.kind == SHEET_CONFIRM) {
            view.sheet = null;
            if (s.sel == 0) delete(targets);
            return;
        }
        int id = s.ids[s.sel];
        File f = targets.isEmpty() ? null : targets.get(0);
        switch (id) {
            case M_PASTE: view.sheet = null; paste(); break;
            case M_CLEARCLIP: view.sheet = null; clip.clear(); break;
            case M_ACTIONS: openCtx(); break;
            case M_NEWDIR: openInput(IN_NEWDIR, null); break;
            case M_MARKALL:
                view.sheet = null;
                for (Fs.Entry e : view.items) view.marked.add(e.name);
                break;
            case M_UNMARK: view.sheet = null; view.marked.clear(); break;
            case M_PLACES: view.sheet = null; showPlaces(dir); break;
            case M_STORAGE: openStorage(); break;
            case M_EXIT:
                view.sheet = null;
                if (pick) setResult(RESULT_CANCELED);
                finish();
                break;
            case C_OPEN: {
                view.sheet = null;
                Fs.Entry e = view.current();
                if (e != null) open(e);
                break;
            }
            case C_OPENAS: openAsMenu(); break;
            case C_SEND: view.sheet = null; send(targets); break;
            case C_COPY: view.sheet = null; toClip(targets, false); break;
            case C_CUT: view.sheet = null; toClip(targets, true); break;
            case C_RENAME: if (f != null) openInput(IN_RENAME, f); break;
            case C_DELETE: openConfirm(); break;
            case C_INFO: openInfo(); break;
            case C_MARK: {
                view.sheet = null;
                if (!view.marked.isEmpty()) view.marked.clear();
                else if (f != null) view.marked.add(f.getName());
                break;
            }
            case OA_TEXT: view.sheet = null; if (f != null) openText(f); break;
            case OA_IMAGE: view.sheet = null; if (f != null) viewAs(f, "image/*", true); break;
            case OA_AUDIO: view.sheet = null; if (f != null) viewAs(f, "audio/*", true); break;
            case OA_VIDEO: view.sheet = null; if (f != null) viewAs(f, "video/*", true); break;
            case OA_ANY: view.sheet = null; if (f != null) viewAs(f, "*/*", true); break;
            default: adjust(id, 1);
        }
    }

    private void adjust(int id, int dir) {
        switch (id) {
            case M_SORT:
                st.sort = (st.sort + dir + Store.SORT.length) % Store.SORT.length;
                reload(null);
                break;
            case M_HIDDEN:
                st.hidden = !st.hidden;
                reload(null);
                break;
            case M_COLOR:
                st.seed = (st.seed + dir + ThemeColors.SEEDS.length) % ThemeColors.SEEDS.length;
                applyTheme();
                break;
            case M_THEME:
                st.dark = !st.dark;
                applyTheme();
                break;
            case M_FONT:
                st.font = Math.max(0, Math.min(Store.FONT.length - 1, st.font + dir));
                view.setFontScale(Store.FONT[st.font]);
                break;
            default:
                return;
        }
        st.save();
        openMenu(id);
    }
}
