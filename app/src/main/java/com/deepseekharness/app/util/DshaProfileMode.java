package com.deepseekharness.app.util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Perfil oficial DSH por padrão; DSHA móvel por opção reversível.
 *
 * <p>Fork 默认启动官方 profile（仅上游两个 bundle），DSHA 移动适配仍可逐个启用。
 * 选择状态由 profile markers 持久化（随备份），本类只做纯分类，供未来原生 UI 使用；
 * 实际切换走既有 register-builtin-plugins.py（--use-official/--use-dsha）。
 * 无 Android 依赖，可单测。Auto-review wrapper 与官方实验包是同一逻辑选择，
 * bulk 操作永不拿 wrapper 替换已选的实验包（与脚本 dsha_bulk_names 同规则）。
 */
public final class DshaProfileMode {

  private DshaProfileMode() {}

  /** 官方 profile：仅上游 bundle。 */
  public static final String MODE_OFFICIAL = "official";

  /** DSHA 完整 profile：官方 + 签名适配。 */
  public static final String MODE_DSHA = "dsha";

  /** 官方实验包：官方侧选择；已选时 bulk 去掉 wrapper，避免替换。 */
  public static final String EXPERIMENTAL_AUTO_REVIEW =
      "@deepseek-ai/dsh-experimental-auto-review";

  /** 签名 wrapper：与实验包互斥，同一逻辑选择。 */
  public static final String WRAPPER_AUTO_REVIEW = "dsh-auto-review";

  /** Profile 形态：官方纯净 / DSHA 完整 / 混合 / 缺官方（无法启动）。 */
  public enum Kind {
    OFFICIAL,
    DSHA,
    CUSTOM,
    BROKEN
  }

  /** 上游官方 bundle（2 个），与 NativeSafeProfile/RuntimeTrial 的隔离 profile 一致。 */
  public static List<String> officialBundles() {
    return BuiltinPluginRegistry.OFFICIAL;
  }

  /**
   * Bulk 切换的签名集合：全部 SIGNED；已选官方实验包时去掉 wrapper，
   * 避免把用户的官方选择替换成 wrapper。
   */
  public static List<String> bulkNames(List<String> selected) {
    List<String> out = new ArrayList<>(BuiltinPluginRegistry.SIGNED);
    if (selected != null && selected.contains(EXPERIMENTAL_AUTO_REVIEW)) {
      out.remove(WRAPPER_AUTO_REVIEW);
    }
    return Collections.unmodifiableList(out);
  }

  public static boolean isOfficialBundle(String name) {
    return name != null && BuiltinPluginRegistry.OFFICIAL.contains(name);
  }

  public static boolean isDshaSigned(String name) {
    return name != null && BuiltinPluginRegistry.SIGNED.contains(name);
  }

  /** 与 guest valid_name 同规则：合法插件名才进解析，不过长、不含空格。 */
  public static boolean isValidName(String name) {
    return name != null
        && name.length() <= 214
        && name.matches("(?:@[a-z0-9][a-z0-9._-]*/)?[a-z0-9][a-z0-9._-]*");
  }

  /** 未知/空回落官方（fail-closed）：fork 默认官方。 */
  public static String normalizeMode(String mode) {
    if (mode != null && MODE_DSHA.equalsIgnoreCase(mode.trim())) return MODE_DSHA;
    return MODE_OFFICIAL;
  }

  /** 按当前 bundles 判定形态；第三方插件不影响判定。 */
  public static Kind kindOf(List<String> bundles) {
    List<String> current = bundles == null ? List.of() : bundles;
    if (!current.containsAll(BuiltinPluginRegistry.OFFICIAL)) return Kind.BROKEN;
    boolean anySigned = false;
    for (String name : BuiltinPluginRegistry.SIGNED) {
      if (current.contains(name)) {
        anySigned = true;
        break;
      }
    }
    if (!anySigned) return Kind.OFFICIAL;
    if (current.containsAll(bulkNames(current))) return Kind.DSHA;
    return Kind.CUSTOM;
  }
}
