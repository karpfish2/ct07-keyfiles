package io.github.keyfiles;

/** «Выбор файла» для других приложений (GET_CONTENT): тот же экран, OK на файле возвращает его. */
public final class PickActivity extends FilesActivity {
    @Override
    boolean pickMode() {
        return true;
    }
}
