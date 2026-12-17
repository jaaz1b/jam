package android.content;

import java.io.File;

/** Stand-in for tests without Android. */
public class Context {
    private final File folder;
    public Context(File folder) { this.folder = folder; }
    public File getNoBackupFilesDir() { return folder; }
    public File getCacheDir() { return folder; }
}
