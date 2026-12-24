package com.deepseekharness.app.backup;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.LinkedHashMap;

/**
 * 只读扫描 Download/SPIG-Harness 与旧 Download/DSHA 中的备份及旧版 tar 备份。
 *
 * <p>只枚举这两个目录下的直接文件，不移动或删除任何文件。Android 11+ 卸载重装后，
 * 旧 MediaStore 行可能不再归属于当前安装，因此「查不到」不能直接等同于「没有备份」。
 * 调用方用 {@link #canSeeAllFiles()} 区分这两种情况，并始终给用户留下 SAF 手动选择入口。</p>
 */
public final class ExternalBackupScanner {
  private static final String[] FOLDERS = {
    com.deepseekharness.app.util.DownloadFolders.CURRENT,
    com.deepseekharness.app.util.DownloadFolders.LEGACY
  };

  private ExternalBackupScanner() {}

  public static final class Candidate {
    public final String name;
    public final Uri uri;
    public final File file;
    public final long modified;
    public final long bytes;

    Candidate(String name, Uri uri, File file, long modified, long bytes) {
      this.name = name == null ? "" : name;
      this.uri = uri;
      this.file = file;
      this.modified = modified;
      this.bytes = bytes;
    }

    public String describe() {
      String size =
          bytes > 0
              ? com.deepseekharness.app.util.Fmt.bytes(bytes)
              : com.deepseekharness.app.util.UiText.text("大小未知");
      String time =
          modified > 0
              ? java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(modified))
              : com.deepseekharness.app.util.UiText.text("时间未知");
      return name + "\n" + time + " · " + size;
    }
  }

  public static final class Scan {
    public final Candidate best;
    public final int readable;
    public final int unreadable;

    Scan(Candidate best, int readable, int unreadable) {
      this.best = best;
      this.readable = readable;
      this.unreadable = unreadable;
    }

    public int total() {
      return readable + unreadable;
    }
  }

  /** 接受 MediaStore 同名去重产生的「.tar (1).gz」或「(1).dshbak」形式。 */
  public static boolean looksLikeBackupName(String name) {
    return com.deepseekharness.app.util.BackupFileNames.discoverable(name);
  }

  public static boolean canSeeAllFiles() {
    if (Build.VERSION.SDK_INT < 30) return true;
    try {
      return Environment.isExternalStorageManager();
    } catch (Throwable ignored) {
      return false;
    }
  }

  public static Scan scan(Context context) {
    Context app = context.getApplicationContext();
    File downloads =
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
    LinkedHashMap<String, Candidate> found = new LinkedHashMap<>();
    for (String folder : FOLDERS) {
      File directory = new File(downloads, folder);
      if (Build.VERSION.SDK_INT >= 29) scanMediaStore(app, folder, directory, found);
      scanDirectory(directory, folder, found);
    }

    Candidate best = null;
    int readable = 0;
    int unreadable = 0;
    for (Candidate candidate : found.values()) {
      if (canOpen(app, candidate)) {
        readable++;
        if (best == null || candidate.modified > best.modified) best = candidate;
      } else unreadable++;
    }
    return new Scan(best, readable, unreadable);
  }

  @android.annotation.TargetApi(Build.VERSION_CODES.Q)
  private static void scanMediaStore(
      Context app, String folder, File directory, LinkedHashMap<String, Candidate> found) {
    try {
      Uri collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
      String path = Environment.DIRECTORY_DOWNLOADS;
      String selection =
          MediaStore.MediaColumns.RELATIVE_PATH
              + "=? OR "
              + MediaStore.MediaColumns.RELATIVE_PATH
              + "=?";
      String[] args = {path + "/" + folder + "/", path + "/" + folder};
      ContentResolver resolver = app.getContentResolver();
      try (Cursor cursor =
          resolver.query(
              collection,
              new String[] {
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.DATE_MODIFIED,
                MediaStore.MediaColumns.SIZE
              },
              selection,
              args,
              null)) {
        if (cursor != null)
          while (cursor.moveToNext()) {
            String name = cursor.getString(1);
            if (!looksLikeBackupName(name)) continue;
            Uri uri = ContentUris.withAppendedId(collection, cursor.getLong(0));
            long modified = cursor.isNull(2) ? 0L : cursor.getLong(2) * 1000L;
            long bytes = cursor.isNull(3) ? 0L : cursor.getLong(3);
            addIfAbsent(
                found,
                folder,
                name,
                new Candidate(name, uri, new File(directory, name), modified, bytes));
          }
      }
    } catch (Throwable ignored) {
    }
  }

  private static void scanDirectory(
      File directory, String folder, LinkedHashMap<String, Candidate> found) {
    try {
      File[] files = directory.listFiles();
      if (files != null)
        for (File file : files) {
          if (!file.isFile() || !looksLikeBackupName(file.getName())) continue;
          addIfAbsent(
              found,
              folder,
              file.getName(),
              new Candidate(
                  file.getName(), null, file, file.lastModified(), file.length()));
        }
    } catch (Throwable ignored) {
    }
  }

  /** 同一目录内同名文件只保留一条；不同目录的同名文件仍各自保留。 */
  private static void addIfAbsent(
      LinkedHashMap<String, Candidate> found, String folder, String name, Candidate candidate) {
    found.putIfAbsent(folder + "/" + name, candidate);
  }

  private static boolean canOpen(Context context, Candidate candidate) {
    if (candidate.uri != null) {
      try (InputStream input = context.getContentResolver().openInputStream(candidate.uri)) {
        if (input != null && input.read() != -1) return true;
      } catch (Throwable ignored) {
      }
    }
    if (candidate.file != null) {
      try (InputStream input = new FileInputStream(candidate.file)) {
        return input.read() != -1;
      } catch (Throwable ignored) {
      }
    }
    return false;
  }

  /** 只认用户数据本体，不能把离线包自带的版本标记当成已有会话。 */
  public static boolean hasUserData(File root) {
    try {
      File dsh = new File(root, "root/.dsh");
      String[] probes = {
        "sessions",
        "storages",
        "settings.yaml",
        "settings.json",
        ".credentials.yaml",
        ".credentials",
        ".dsha-apikey"
      };
      for (String name : probes) {
        File file = new File(dsh, name);
        if (file.isDirectory()) {
          String[] children = file.list();
          if (children != null && children.length > 0) return true;
        } else if (file.isFile() && file.length() > 0) return true;
      }
      File files = root.getParentFile().getParentFile();
      File stable = new File(files, "user-data-v5/dsh");
      for (String name : probes) {
        File file = new File(stable, name);
        if (file.isDirectory()) {
          String[] children = file.list();
          if (children != null && children.length > 0) return true;
        } else if (file.isFile() && file.length() > 0) return true;
      }
      return false;
    } catch (Throwable unreadable) {
      // 判不清时宁可不自动恢复，避免覆盖未知用户数据。
      return true;
    }
  }
}
