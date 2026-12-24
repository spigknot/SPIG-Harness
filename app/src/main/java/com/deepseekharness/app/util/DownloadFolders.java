package com.deepseekharness.app.util;

/** 新导出只写入当前目录，原目录仅供查找已有备份。 */
public final class DownloadFolders {
  public static final String CURRENT = "SPIG-Harness";
  public static final String LEGACY = "DSHA";
  public static final String RELATIVE_PATH = "Download/" + CURRENT + "/";

  /** 旧回执未记录路径；不把旧备份误报为新目录中的文件。 */
  public static String receiptPath(Object recorded) {
    return RELATIVE_PATH.equals(recorded) ? RELATIVE_PATH : "Download/" + LEGACY + "/";
  }

  private DownloadFolders() {}
}
