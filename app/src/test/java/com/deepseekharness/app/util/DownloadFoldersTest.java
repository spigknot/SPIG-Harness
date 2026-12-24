package com.deepseekharness.app.util;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class DownloadFoldersTest {
  @Test
  public void oldReceiptsStillPointToTheOriginalDirectory() {
    assertEquals("Download/DSHA/", DownloadFolders.receiptPath(null));
    assertEquals("Download/SPIG-Harness/", DownloadFolders.RELATIVE_PATH);
    assertEquals("Download/SPIG-Harness/", DownloadFolders.receiptPath(DownloadFolders.RELATIVE_PATH));
  }
}
