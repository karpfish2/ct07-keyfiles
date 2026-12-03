package io.github.keyfiles;

import android.content.Context;
import android.content.SharedPreferences;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** Настройки, типы файлов и форматирование. */
final class Store {
    static final float[] FONT = {0.88f, 1f, 1.12f, 1.25f, 1.3f};
    static final String[] SORT = {"Имя", "Дата", "Размер", "Тип"};
    static final String[] CHARSET = {"Авто", "UTF-8", "Windows-1251", "KOI8-R", "CP866"};

    static final int T_DIR = 0, T_IMAGE = 1, T_VIDEO = 2, T_AUDIO = 3, T_TEXT = 4, T_APK = 5, T_ARCHIVE = 6,
            T_DOC = 7, T_OTHER = 8;

    private static final String[] TEXT_EXT = {"txt", "log", "json", "xml", "csv", "md", "ini", "conf", "cfg",
            "prop", "properties", "sh", "java", "c", "h", "cpp", "py", "js", "css", "srt", "lrc", "m3u", "yml",
            "yaml", "tsv", "nfo", "rc", "kl"};
    private static final String[] ARCH_EXT = {"zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "jar"};
    private static final String[] DOC_EXT = {"pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "rtf",
            "epub", "fb2", "djvu", "vcf"};

    int seed, font, sort, charset;
    boolean dark, hidden;
    String lastDir;

    private final SharedPreferences p;

    Store(Context c) {
        p = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        seed = clamp(p.getInt("seed", ThemeColors.defaultSeed(c, 4)), ThemeColors.SEEDS.length);
        dark = p.getBoolean("dark", true);
        font = clamp(p.getInt("font", 1), FONT.length);
        sort = clamp(p.getInt("sort", 0), SORT.length);
        hidden = p.getBoolean("hidden", false);
        lastDir = p.getString("lastDir", null);
    }

    private static int clamp(int v, int n) {
        return Math.max(0, Math.min(n - 1, v));
    }

    void save() {
        p.edit().putInt("seed", seed).putBoolean("dark", dark).putInt("font", font).putInt("sort", sort)
                .putBoolean("hidden", hidden).putString("lastDir", lastDir).apply();
    }

    // ---------------- типы ----------------

    static String ext(String name) {
        int dot = name.lastIndexOf('.');
        return dot <= 0 || dot == name.length() - 1 ? "" : name.substring(dot + 1).toLowerCase(Locale.US);
    }

    private static boolean in(String e, String[] list) {
        for (String s : list) if (s.equals(e)) return true;
        return false;
    }

    static boolean isText(String name) {
        return in(ext(name), TEXT_EXT);
    }

    /** MIME по расширению; null — неизвестно. */
    static String mime(String name) {
        String e = ext(name);
        if (e.isEmpty()) return null;
        String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(e);
        if (m != null) return m;
        switch (e) {
            case "aac": return "audio/aac";
            case "amr": return "audio/amr";
            case "m4a": return "audio/mp4";
            case "opus": return "audio/ogg";
            case "flac": return "audio/flac";
            case "mkv": return "video/x-matroska";
            case "apk": return "application/vnd.android.package-archive";
            case "fb2": return "application/x-fictionbook+xml";
            case "json": return "application/json";
        }
        if (in(e, TEXT_EXT)) return "text/plain";
        return null;
    }

    static int type(String name) {
        String e = ext(name);
        if (e.equals("apk")) return T_APK;
        if (in(e, ARCH_EXT)) return T_ARCHIVE;
        if (in(e, TEXT_EXT)) return T_TEXT;
        if (in(e, DOC_EXT)) return T_DOC;
        String m = mime(name);
        if (m == null) return T_OTHER;
        if (m.startsWith("image/")) return T_IMAGE;
        if (m.startsWith("video/")) return T_VIDEO;
        if (m.startsWith("audio/") || m.equals("application/ogg")) return T_AUDIO;
        if (m.startsWith("text/")) return T_TEXT;
        return T_OTHER;
    }

    static String typeName(int type, String name) {
        switch (type) {
            case T_DIR: return "Папка";
            case T_IMAGE: return "Изображение";
            case T_VIDEO: return "Видео";
            case T_AUDIO: return "Аудио";
            case T_TEXT: return "Текст";
            case T_APK: return "Приложение";
            case T_ARCHIVE: return "Архив";
        }
        String e = ext(name);
        return e.isEmpty() ? "Файл" : e.toUpperCase(Locale.US);
    }

    /** Подходит ли файл под запрошенный MIME («image/*», «* / *», «audio/amr»…). */
    static boolean matches(String name, String want) {
        if (want == null || want.isEmpty() || want.startsWith("*")) return true;
        String m = mime(name);
        if (m == null) return false;
        if (want.endsWith("/*")) return m.startsWith(want.substring(0, want.length() - 1));
        return m.equalsIgnoreCase(want);
    }

    // ---------------- форматирование ----------------

    static String size(long b) {
        if (b < 1024) return b + " Б";
        String[] u = {"КБ", "МБ", "ГБ"};
        double v = b / 1024.0;
        int k = 0;
        while (v >= 1024 && k < u.length - 1) { v /= 1024; k++; }
        if (v >= 100 || k == 0) return Math.round(v) + " " + u[k];
        return String.format(Locale.US, "%.1f", v).replace('.', ',') + " " + u[k];
    }

    /** Коротко «1,6 из 1,8 ГБ» (единица одна) или «512 МБ из 1,8 ГБ». */
    static String sizeOf(long part, long total) {
        String a = size(part), b = size(total);
        int i = a.lastIndexOf(' '), j = b.lastIndexOf(' ');
        if (i > 0 && j > 0 && a.substring(i).equals(b.substring(j))) a = a.substring(0, i);
        return a + " из " + b;
    }

    static String date(long t) {
        Calendar now = Calendar.getInstance(), c = Calendar.getInstance();
        c.setTimeInMillis(t);
        String f = c.get(Calendar.YEAR) == now.get(Calendar.YEAR) ? "d MMM, HH:mm" : "d MMM yyyy";
        return new SimpleDateFormat(f, new Locale("ru")).format(new Date(t));
    }

    static String fullDate(long t) {
        return new SimpleDateFormat("d MMM yyyy, HH:mm", new Locale("ru")).format(new Date(t));
    }

    /** «3 объекта», «1 объект», «12 объектов». */
    static String items(int n) {
        return n + " " + plural(n, "объект", "объекта", "объектов");
    }

    static String plural(int n, String one, String few, String many) {
        int m10 = n % 10, m100 = n % 100;
        if (m10 == 1 && m100 != 11) return one;
        if (m10 >= 2 && m10 <= 4 && (m100 < 12 || m100 > 14)) return few;
        return many;
    }

    static String files(int n) {
        return n + " " + plural(n, "файл", "файла", "файлов");
    }
}
