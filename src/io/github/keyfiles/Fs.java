package io.github.keyfiles;

import android.content.ContentResolver;
import android.content.Context;
import android.media.MediaScannerConnection;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Файловые операции. Всё, кроме форматирования, вызывается из рабочего потока. */
final class Fs {
    private Fs() {}

    static final class Entry {
        File file;
        String name, sub;
        boolean dir;
        int type, count = -1; // count — число объектов в папке
        long size, time;
        boolean place; // пункт экрана «Места»
        boolean storage; // «Внутренняя память»: не открывается как папка, показывает панель «Память»
        float used = -1; // доля занятого места тома (полоса на «Местах»), -1 — не показывать
    }

    /** Прогресс операции: поля пишет рабочий поток, UI читает по таймеру. */
    static final class Progress {
        final String title;
        volatile String current = "";
        volatile long doneBytes, totalBytes;
        volatile int doneFiles, totalFiles, errors;
        volatile boolean cancel, counting = true;
        String error; // фатальная ошибка до начала (нет места и т. п.)
        final List<String> gone = new ArrayList<>(), added = new ArrayList<>();
        File last; // последний созданный объект верхнего уровня — выделить его после операции

        Progress(String title) {
            this.title = title;
        }
    }

    // ---------------- место на томе ----------------

    /*
     * MTK-патч libcore (лог «Posix: MTK_SHARED_SDCARD») подменяет statvfs для путей ровно «/data» и
     * «/storage/emulated/0»: total = 4 ГиБ (паспортный объём ПЗУ), free — выдуманный. Путь «<том>/.»
     * под сравнение не попадает и даёт настоящие цифры того же тома.
     */
    private static File real(File f) {
        return new File(f, ".");
    }

    static long usable(File f) {
        return real(f).getUsableSpace();
    }

    static long total(File f) {
        return real(f).getTotalSpace();
    }

    // ---------------- листинг ----------------

    static List<Entry> list(File dir, boolean hidden, int sort, String want) {
        List<Entry> out = new ArrayList<>();
        File[] fs = dir.listFiles();
        if (fs == null) return null;
        for (File f : fs) {
            String n = f.getName();
            if (!hidden && n.startsWith(".")) continue;
            Entry e = new Entry();
            e.file = f;
            e.name = n;
            e.dir = f.isDirectory();
            e.time = f.lastModified();
            if (e.dir) {
                e.type = Store.T_DIR;
                String[] kids = f.list();
                if (kids != null) {
                    int c = 0;
                    for (String k : kids) if (hidden || !k.startsWith(".")) c++;
                    e.count = c;
                }
            } else {
                if (want != null && !Store.matches(n, want)) continue;
                e.type = Store.type(n);
                e.size = f.length();
            }
            out.add(e);
        }
        sort(out, sort);
        return out;
    }

    static void sort(List<Entry> l, final int sort) {
        Collections.sort(l, new Comparator<Entry>() {
            @Override
            public int compare(Entry a, Entry b) {
                if (a.dir != b.dir) return a.dir ? -1 : 1;
                int r = 0;
                switch (sort) {
                    case 1: r = Long.compare(b.time, a.time); break;
                    case 2: if (!a.dir) r = Long.compare(b.size, a.size); break;
                    case 3: if (!a.dir) r = Store.ext(a.name).compareTo(Store.ext(b.name)); break;
                }
                return r != 0 ? r : natural(a.name, b.name);
            }
        });
    }

    /** Сравнение «по-человечески»: без учёта регистра, числа как числа (file2 < file10). */
    static int natural(String a, String b) {
        int i = 0, j = 0, na = a.length(), nb = b.length();
        while (i < na && j < nb) {
            char ca = a.charAt(i), cb = b.charAt(j);
            if (Character.isDigit(ca) && Character.isDigit(cb)) {
                int si = i, sj = j;
                while (si < na && a.charAt(si) == '0') si++;
                while (sj < nb && b.charAt(sj) == '0') sj++;
                int ei = si, ej = sj;
                while (ei < na && Character.isDigit(a.charAt(ei))) ei++;
                while (ej < nb && Character.isDigit(b.charAt(ej))) ej++;
                int la = ei - si, lb = ej - sj;
                if (la != lb) return la - lb;
                for (int k = 0; k < la; k++) {
                    int d = a.charAt(si + k) - b.charAt(sj + k);
                    if (d != 0) return d;
                }
                i = ei;
                j = ej;
                continue;
            }
            int d = Character.toLowerCase(ca) - Character.toLowerCase(cb);
            if (d != 0) return d;
            i++;
            j++;
        }
        return (na - i) - (nb - j);
    }

    // ---------------- подсчёт ----------------

    /** [байты, файлы, папки] рекурсивно; прерывается флагом. */
    static long[] measure(File f, Progress p) {
        long[] r = new long[3];
        walk(f, r, p, null);
        return r;
    }

    private static void walk(File f, long[] r, Progress p, List<String> paths) {
        if (p != null && p.cancel) return;
        if (f.isDirectory()) {
            r[2]++;
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) walk(k, r, p, paths);
        } else {
            r[0] += f.length();
            r[1]++;
            if (paths != null) paths.add(f.getPath());
        }
    }

    /** Имя, которого ещё нет в папке: «фото.jpg» → «фото (1).jpg». */
    static File unique(File dir, String name, boolean isDir) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        int dot = name.lastIndexOf('.');
        boolean hasExt = dot > 0 && !isDir;
        String base = hasExt ? name.substring(0, dot) : name, ext = hasExt ? name.substring(dot) : "";
        for (int k = 1; ; k++) {
            f = new File(dir, base + " (" + k + ")" + ext);
            if (!f.exists()) return f;
        }
    }

    static boolean inside(File child, File parent) {
        try {
            String c = child.getCanonicalPath(), p = parent.getCanonicalPath();
            return c.equals(p) || c.startsWith(p.endsWith("/") ? p : p + "/");
        } catch (IOException e) {
            return false;
        }
    }

    static boolean validName(String n) {
        return n != null && !n.trim().isEmpty() && n.indexOf('/') < 0 && !n.equals(".") && !n.equals("..")
                && n.indexOf('\0') < 0;
    }

    // ---------------- копирование / перемещение ----------------

    static void copy(List<File> src, File dest, boolean move, Progress p) {
        long[] tot = new long[3];
        List<String> srcPaths = new ArrayList<>();
        for (File f : src) {
            if (f.isDirectory() && inside(dest, f)) {
                p.error = move ? "Нельзя переместить папку в саму себя" : "Нельзя скопировать папку в саму себя";
                return;
            }
            walk(f, tot, p, srcPaths);
        }
        p.totalBytes = tot[0];
        p.totalFiles = (int) tot[1];
        p.counting = false;
        if (p.cancel) return;
        boolean sameDirMove = false;
        for (File f : src) if (move && dest.equals(f.getParentFile())) sameDirMove = true;
        if (!move && tot[0] > usable(dest)) {
            p.error = "Недостаточно места: нужно " + Store.size(tot[0]);
            return;
        }
        byte[] buf = new byte[64 * 1024];
        for (File f : src) {
            if (p.cancel) break;
            if (move && dest.equals(f.getParentFile())) continue; // уже здесь
            File to = unique(dest, f.getName(), f.isDirectory());
            if (move && f.renameTo(to)) { // тот же раздел — мгновенно
                long[] m = new long[3];
                List<String> np = new ArrayList<>();
                walk(to, m, null, np);
                p.added.addAll(np);
                p.doneBytes += m[0];
                p.doneFiles += (int) m[1];
                p.last = to;
                continue;
            }
            if (move && tot[0] > usable(dest)) {
                p.error = "Недостаточно места: нужно " + Store.size(tot[0]);
                break;
            }
            boolean ok = copyTree(f, to, buf, p);
            p.last = to;
            if (ok && move && !p.cancel) deleteTree(f, null);
        }
        if (move) for (String s : srcPaths) if (!new File(s).exists()) p.gone.add(s);
        if (sameDirMove && src.size() == 1) p.error = "Файл уже в этой папке";
    }

    private static boolean copyTree(File from, File to, byte[] buf, Progress p) {
        if (p.cancel) return false;
        if (from.isDirectory()) {
            if (!to.mkdirs() && !to.isDirectory()) { p.errors++; return false; }
            File[] kids = from.listFiles();
            boolean ok = true;
            if (kids != null) for (File k : kids) ok &= copyTree(k, new File(to, k.getName()), buf, p);
            to.setLastModified(from.lastModified());
            return ok;
        }
        p.current = from.getName();
        FileInputStream in = null;
        FileOutputStream out = null;
        boolean ok = false;
        try {
            in = new FileInputStream(from);
            out = new FileOutputStream(to);
            int n;
            while ((n = in.read(buf)) > 0) {
                if (p.cancel) break;
                out.write(buf, 0, n);
                p.doneBytes += n;
            }
            out.getFD().sync();
            ok = !p.cancel;
        } catch (IOException e) {
            ok = false;
        } finally {
            try { if (in != null) in.close(); } catch (IOException ignored) { }
            try { if (out != null) out.close(); } catch (IOException ignored) { }
        }
        if (ok) {
            to.setLastModified(from.lastModified());
            p.added.add(to.getPath());
            p.doneFiles++;
        } else {
            to.delete(); // не оставлять обрезанный файл
            if (!p.cancel) p.errors++;
        }
        return ok;
    }

    // ---------------- удаление ----------------

    static void delete(List<File> src, Progress p) {
        long[] tot = new long[3];
        List<String> paths = new ArrayList<>();
        for (File f : src) walk(f, tot, p, paths);
        p.totalFiles = (int) tot[1];
        p.counting = false;
        for (File f : src) {
            if (p.cancel) break;
            if (!deleteTree(f, p)) p.errors++;
        }
        for (String s : paths) if (!new File(s).exists()) p.gone.add(s);
    }

    private static boolean deleteTree(File f, Progress p) {
        if (p != null && p.cancel) return false;
        boolean ok = true;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) ok &= deleteTree(k, p);
        } else if (p != null) {
            p.current = f.getName();
        }
        boolean isFile = !f.isDirectory();
        ok &= f.delete();
        if (ok && isFile && p != null) p.doneFiles++;
        return ok;
    }

    // ---------------- переименование ----------------

    static File rename(File f, String name, Progress p) {
        File to = new File(f.getParentFile(), name);
        List<String> before = new ArrayList<>();
        walk(f, new long[3], null, before);
        if (!f.renameTo(to)) return null;
        p.gone.addAll(before);
        walk(to, new long[3], null, p.added);
        return to;
    }

    // ---------------- медиатека ----------------

    /**
     * Сообщить медиатеке об изменениях, чтобы галерея и музыка не показывали призраков.
     * Удаляем строки только для путей, которых уже нет (MediaProvider при удалении строки удаляет и файл),
     * и только по точному совпадению пути.
     */
    static void updateMedia(Context ctx, List<String> gone, List<String> added) {
        if (!gone.isEmpty()) {
            ContentResolver cr = ctx.getContentResolver();
            for (int i = 0; i < gone.size(); i += 50) {
                List<String> part = new ArrayList<>();
                for (String s : gone.subList(i, Math.min(gone.size(), i + 50))) if (!new File(s).exists()) part.add(s);
                if (part.isEmpty()) continue;
                StringBuilder w = new StringBuilder(MediaStore.MediaColumns.DATA).append(" IN (");
                for (int k = 0; k < part.size(); k++) w.append(k == 0 ? "?" : ",?");
                w.append(')');
                try {
                    cr.delete(MediaStore.Files.getContentUri("external"), w.toString(), part.toArray(new String[0]));
                } catch (Exception ignored) {
                }
            }
        }
        if (!added.isEmpty()) {
            try {
                MediaScannerConnection.scanFile(ctx.getApplicationContext(), added.toArray(new String[0]), null, null);
            } catch (Exception ignored) {
            }
        }
    }
}
