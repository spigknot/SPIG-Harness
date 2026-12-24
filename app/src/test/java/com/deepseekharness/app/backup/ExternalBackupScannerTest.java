package com.deepseekharness.app.backup;

import static org.junit.Assert.*;

import android.content.ContentProvider;
import android.content.ContentUris;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;

import com.deepseekharness.app.util.DownloadFolders;

import java.io.File;
import java.io.FileNotFoundException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowContentResolver;
import org.robolectric.shadows.ShadowEnvironment;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE, application = android.app.Application.class)
public final class ExternalBackupScannerTest {
  private static final String NAME_A =
      "DSHA-data-v5-aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee.tar.gz";
  private static final String NAME_B =
      "DSHA-data-v5-11111111-2222-3333-4444-555555555555.tar.gz";
  private static final String LEGACY_NAME = "DSHA-backup-2026-01-01.tar.gz";

  @Rule public TemporaryFolder temporary = new TemporaryFolder();

  private File downloads;
  private File currentDirectory;
  private File legacyDirectory;
  private MediaProvider provider;

  @Before
  public void setUp() throws Exception {
    ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED);
    File external = temporary.newFolder("external");
    ShadowEnvironment.setExternalStoragePublicDirectory(external.toPath());
    downloads = new File(external, Environment.DIRECTORY_DOWNLOADS);
    currentDirectory = new File(downloads, DownloadFolders.CURRENT);
    legacyDirectory = new File(downloads, DownloadFolders.LEGACY);
    assertTrue(currentDirectory.mkdirs());
    assertTrue(legacyDirectory.mkdirs());
    provider = new MediaProvider();
    var info = new android.content.pm.ProviderInfo();
    info.authority = "media";
    info.exported = true;
    info.grantUriPermissions = true;
    provider.attachInfo(RuntimeEnvironment.getApplication(), info);
    ShadowContentResolver.registerProviderInternal("media", provider);
  }

  @Test
  public void filesInCurrentAndLegacyFoldersAreDiscovered() throws Exception {
    File current = backup(currentDirectory, NAME_A, 1, 2_000L);
    File legacy = backup(legacyDirectory, LEGACY_NAME, 2, 1_000L);
    backup(new File(currentDirectory, "nested"), NAME_B, 3, 9_000L);
    backup(new File(downloads, "Other"), NAME_B, 4, 8_000L);
    backup(currentDirectory, "notes.txt", 5, 7_000L);
    File directoryNamedLikeBackup = new File(legacyDirectory, "DSHA-backup-directory.tar.gz");
    assertTrue(directoryNamedLikeBackup.mkdirs());

    ExternalBackupScanner.Scan scan = scan();

    assertEquals(2, scan.readable);
    assertEquals(0, scan.unreadable);
    assertEquals(2, scan.total());
    assertNotNull(scan.best);
    assertEquals(NAME_A, scan.best.name);
    assertEquals(current.getAbsolutePath(), scan.best.file.getAbsolutePath());
    assertTrue(current.exists());
    assertTrue(legacy.exists());
  }

  @Test
  public void mediaStoreRowsInBothFoldersAreDiscovered() throws Exception {
    File stored = temporary.newFolder("stored");
    File currentBacking = new File(stored, NAME_A);
    Files.write(currentBacking.toPath(), new byte[] {1});
    File legacyBacking = new File(stored, NAME_B);
    Files.write(legacyBacking.toPath(), new byte[] {2});
    provider.add(DownloadFolders.CURRENT, NAME_A, 100, 1, currentBacking);
    provider.add(DownloadFolders.LEGACY, NAME_B, 200, 1, legacyBacking);

    ExternalBackupScanner.Scan scan = scan();

    assertEquals(2, scan.readable);
    assertEquals(0, scan.unreadable);
    assertEquals(2, scan.total());
    assertNotNull(scan.best);
    assertEquals(NAME_B, scan.best.name);
    assertNotNull(scan.best.uri);
    assertEquals(new File(legacyDirectory, NAME_B), scan.best.file);
  }

  @Test
  public void mediaStoreAndFilesystemDuplicatesAreCountedOnce() throws Exception {
    File current = backup(currentDirectory, NAME_A, 1, 2_000L);
    File legacy = backup(legacyDirectory, NAME_B, 2, 1_000L);
    provider.add(DownloadFolders.CURRENT, NAME_A, 2, 1, current);
    provider.add(DownloadFolders.LEGACY, NAME_B, 1, 1, legacy);

    ExternalBackupScanner.Scan scan = scan();

    assertEquals(2, scan.total());
    assertEquals(2, scan.readable);
    assertEquals(0, scan.unreadable);
    assertNotNull(scan.best);
    assertEquals(NAME_A, scan.best.name);
    assertNotNull(scan.best.uri);
    assertTrue(current.exists());
    assertTrue(legacy.exists());
  }

  @Test
  public void sameFileNameInBothFoldersIsNotLost() throws Exception {
    File current = backup(currentDirectory, NAME_A, 1, 1_000L);
    File legacy = backup(legacyDirectory, NAME_A, 2, 2_000L);

    ExternalBackupScanner.Scan scan = scan();

    assertEquals(2, scan.total());
    assertEquals(2, scan.readable);
    assertEquals(0, scan.unreadable);
    assertNotNull(scan.best);
    assertEquals(NAME_A, scan.best.name);
    assertEquals(legacy.getAbsolutePath(), scan.best.file.getAbsolutePath());
    assertTrue(current.exists());
    assertTrue(legacy.exists());
  }

  @Test
  public void filesystemFileRemainsReadableWhenMediaStoreUriCannotOpen() throws Exception {
    File file = backup(currentDirectory, NAME_A, 1, 1_000L);
    provider.add(DownloadFolders.CURRENT, NAME_A, 1, 1, null);

    ExternalBackupScanner.Scan scan = scan();

    assertEquals(1, scan.total());
    assertEquals(1, scan.readable);
    assertEquals(0, scan.unreadable);
    assertNotNull(scan.best);
    assertEquals(file.getAbsolutePath(), scan.best.file.getAbsolutePath());
  }

  @Test
  public void unreadableMediaStoreRowsAreCountedWithoutBeingDropped() {
    provider.add(DownloadFolders.LEGACY, NAME_A, 1, 1, null);

    ExternalBackupScanner.Scan scan = scan();

    assertEquals(1, scan.total());
    assertEquals(0, scan.readable);
    assertEquals(1, scan.unreadable);
    assertNull(scan.best);
  }

  @Test
  public void mediaStoreQueriesStayWithinBothBackupFolders() {
    scan();

    assertFalse(provider.queries.isEmpty());
    Set<String> allowed =
        new HashSet<>(
            Arrays.asList(
                Environment.DIRECTORY_DOWNLOADS + "/" + DownloadFolders.CURRENT + "/",
                Environment.DIRECTORY_DOWNLOADS + "/" + DownloadFolders.CURRENT,
                Environment.DIRECTORY_DOWNLOADS + "/" + DownloadFolders.LEGACY + "/",
                Environment.DIRECTORY_DOWNLOADS + "/" + DownloadFolders.LEGACY));
    Set<String> requested = new HashSet<>();
    for (Query query : provider.queries) {
      assertNotNull(query.selection);
      assertTrue(query.selection.contains(MediaStore.MediaColumns.RELATIVE_PATH));
      for (String arg : query.args) {
        assertTrue(allowed.contains(arg));
        requested.add(arg);
      }
    }
    assertEquals(allowed, requested);
  }

  private static ExternalBackupScanner.Scan scan() {
    return ExternalBackupScanner.scan(RuntimeEnvironment.getApplication());
  }

  private static File backup(File directory, String name, int content, long modified)
      throws Exception {
    assertTrue(directory.mkdirs() || directory.isDirectory());
    File file = new File(directory, name);
    Files.write(file.toPath(), new byte[] {(byte) content});
    assertTrue(file.setLastModified(modified));
    return file;
  }

  private static final class Row {
    final long id;
    final String folder;
    final String name;
    final long modifiedSeconds;
    final long size;
    final File backing;

    Row(long id, String folder, String name, long modifiedSeconds, long size, File backing) {
      this.id = id;
      this.folder = folder;
      this.name = name;
      this.modifiedSeconds = modifiedSeconds;
      this.size = size;
      this.backing = backing;
    }
  }

  private static final class Query {
    final String selection;
    final String[] args;

    Query(String selection, String[] args) {
      this.selection = selection;
      this.args = args;
    }
  }

  public static final class MediaProvider extends ContentProvider {
    final List<Row> rows = new ArrayList<>();
    final List<Query> queries = new ArrayList<>();
    private long nextId = 1;

    void add(String folder, String name, long modifiedSeconds, long size, File backing) {
      rows.add(new Row(nextId++, folder, name, modifiedSeconds, size, backing));
    }

    @Override
    public boolean onCreate() {
      return true;
    }

    @Override
    public Cursor query(
        Uri uri, String[] columns, String selection, String[] args, String sortOrder) {
      queries.add(new Query(selection, args == null ? new String[0] : args.clone()));
      MatrixCursor cursor = new MatrixCursor(columns);
      String requested = args == null || args.length == 0 ? "" : args[0];
      for (Row row : rows) {
        String relative = Environment.DIRECTORY_DOWNLOADS + "/" + row.folder + "/";
        if (!requested.equals(relative)) continue;
        Object[] values = new Object[columns.length];
        for (int i = 0; i < columns.length; i++) {
          switch (columns[i]) {
            case MediaStore.MediaColumns._ID:
              values[i] = row.id;
              break;
            case MediaStore.MediaColumns.DISPLAY_NAME:
              values[i] = row.name;
              break;
            case MediaStore.MediaColumns.DATE_MODIFIED:
              values[i] = row.modifiedSeconds;
              break;
            case MediaStore.MediaColumns.SIZE:
              values[i] = row.size;
              break;
            default:
              values[i] = null;
              break;
          }
        }
        cursor.addRow(values);
      }
      return cursor;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
      long id;
      try {
        id = ContentUris.parseId(uri);
      } catch (RuntimeException error) {
        throw new FileNotFoundException(uri.toString());
      }
      for (Row row : rows) {
        if (row.id == id && row.backing != null)
          return ParcelFileDescriptor.open(row.backing, ParcelFileDescriptor.MODE_READ_ONLY);
      }
      throw new FileNotFoundException(uri.toString());
    }

    @Override
    public String getType(Uri uri) {
      return "application/gzip";
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
      return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] args) {
      return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] args) {
      return 0;
    }
  }
}
