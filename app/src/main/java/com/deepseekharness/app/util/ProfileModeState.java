package com.deepseekharness.app.util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * register-builtin-plugins.py 文本契约的纯解析：--profile-state 查询与整档切换回执。
 *
 * <p>无 Android 依赖，可单测。脚本行格式：
 * PROFILE_STATE_BUNDLES: &lt;空格分隔，可空&gt;、PROFILE_STATE_DISABLED: &lt;同上&gt;、
 * PROFILE_STATE_OK；切换成功行 PROFILE_MODE_OFFICIAL_OK / PROFILE_MODE_DSHA_OK。
 * 插件名不含空格（guest valid_name 保证），任一 token 非法即整体判失败。
 */
public final class ProfileModeState {

  private ProfileModeState() {}

  /** --profile-state 的一次完整解析；失败返回 null（未知状态，不猜测）。 */
  public static final class Snapshot {
    public final List<String> bundles;
    public final List<String> disabled;

    Snapshot(List<String> bundles, List<String> disabled) {
      this.bundles = bundles;
      this.disabled = disabled;
    }

    /** 用 DshaProfileMode 判定形态；生产调用方显示真实状态的唯一入口。 */
    public DshaProfileMode.Kind kind() {
      return DshaProfileMode.kindOf(bundles);
    }
  }

  /** 解析 --profile-state 输出；缺 OK 行、缺行或 token 非法即返回 null。 */
  public static Snapshot parse(String output) {
    if (output == null) return null;
    List<String> bundles = null;
    List<String> disabled = null;
    boolean ok = false;
    for (String raw : output.split("\n")) {
      String line = raw.trim();
      // 插件名只允许小写，大写 FAIL / ERROR 只可能来自失败行：直接判未知。
      if (line.contains("FAIL") || line.startsWith("ERROR")) return null;
      if (line.startsWith("PROFILE_STATE_BUNDLES:")) {
        bundles = splitNames(line.substring("PROFILE_STATE_BUNDLES:".length()));
      } else if (line.startsWith("PROFILE_STATE_DISABLED:")) {
        disabled = splitNames(line.substring("PROFILE_STATE_DISABLED:".length()));
      } else if (line.equals("PROFILE_STATE_OK")) {
        ok = true;
      }
    }
    if (!ok || bundles == null || disabled == null) return null;
    return new Snapshot(
        Collections.unmodifiableList(bundles), Collections.unmodifiableList(disabled));
  }

  /** 整档切换成功回执（任一方向）；失败输出返回 false。 */
  public static boolean switchCompleted(String output) {
    return output != null
        && (output.contains("PROFILE_MODE_OFFICIAL_OK")
            || output.contains("PROFILE_MODE_DSHA_OK"));
  }

  private static List<String> splitNames(String rest) {
    List<String> out = new ArrayList<>();
    String trimmed = rest.trim();
    if (trimmed.isEmpty()) return out;
    for (String token : trimmed.split("\\s+")) {
      if (!DshaProfileMode.isValidName(token)) return null;
      out.add(token);
    }
    return out;
  }
}
