package com.deepseekharness.app.util;

/**
 * 全局常量统一管理：端口 / 路径 / SharedPreferences 键 / dsh 版本。
 * 骨架阶段只保留框架不变式，其余（通知 ID、ADB、LAN token 等）按需回填。
 */
public final class Constants {

  private Constants() {}

  /** SharedPreferences 文件名（全 App 统一） */
  public static final String PREFS = "deepseekharness";

  /** Fork SPIG-Harness: link do repositório aponta para spigknot/SPIG-Harness; links de autor e relatórios históricos mantêm a origem. */
  public static final String REPOSITORY_URL = "https://github.com/spigknot/SPIG-Harness";

  public static final String SITE_HOST = "dsha.cc";
  public static final String SITE_URL = "https://" + SITE_HOST + "/";

  // ================= 端口契约（框架不变式，见 AGENTS.md） =================
  /** WebUI 默认端口 */
  public static final int DSH_WEB_PORT = 3080;

  /** App 能力桥（agent 调 Android）端口 */
  public static final int SHELL_BRIDGE_PORT = 3090;

  /** 局域网反向代理端口 */
  public static final int LAN_BRIDGE_PORT = 3081;

  /** ADB 传统连接端口（兜底，非可靠路径） */
  public static final int ADB_DEFAULT_CONNECT_PORT = 5555;

  // ================= 通知 ID（全局唯一，禁止重复） =================
  /** 危险命令确认通知（3090 桥） */
  public static final int NOTIF_SHELL_CONFIRM = NotificationIds.SHELL_CONFIRM;

  // ================= dsh 版本（采用最新 @deepseek-ai/dsh） =================
  /**
   * 当前 APK 内置 dsh 版本（不是远端 latest 标签）。
   * 对应上游 deepseek-ai/deepseek-harness 仓库。
   */
  public static final String DSH_VERSION = "0.2.2-rc.1";

  public static final String DSH_RUNTIME_ID = "dsh-v" + DSH_VERSION;

  /** 全局安装路径下的 dsh 入口（容器内路径，见 WebProcSel 的 cmdline 判据）。 */
  public static final String DSH_BIN_JS = "/usr/local/lib/node_modules/@deepseek-ai/dsh/lib/bin.js";

  // ================= SharedPreferences 键（历史键名保持兼容，见 AGENTS.md） =================
  public static final String KEY_API_KEY = "api_key";
  public static final String KEY_PORT = "port";
  public static final String KEY_WEB_PORT_MODE = "web_port_mode";
  public static final String KEY_MODEL = "model";
  public static final String KEY_WORKDIR = "workdir";
  public static final String KEY_PERMISSION_MODE = "permission_mode";
  public static final String KEY_WELCOMED = "welcomed";

  /** 强制用 GeckoView 内核（系统 WebView 过旧时兜底）。 */
  public static final String KEY_GECKO_CORE = "gecko_core";

  /** 危险 shell 操作需确认（DSH_CONFIRM）。 */
  public static final String KEY_CONFIRM_SHELL = "confirm_shell";

  /** 允许 root shell（--su 提权）。 */
  public static final String KEY_ALLOW_ROOT_SHELL = "allow_root_shell";

  /** Root 命令拦截档位：strict（默认）/ relaxed / full；缺失或非法回落 strict。 */
  public static final String KEY_ROOT_POLICY_MODE = "root_policy_mode";

  /** 启动时检查更新。 */
  public static final String KEY_CHECK_UPDATE = "check_update";

  /** 电脑模式（预览用桌面浏览器 UA）。 */
  public static final String KEY_DESKTOP_MODE = "desktop_mode";

  /** 屏幕常亮：仅本机 UI 行为，默认关闭，不进入备份。 */
  public static final String KEY_KEEP_SCREEN_ON = "ui_keep_screen_on";

  /** 隐藏后台：从最近任务隐藏本应用任务；仅本机 UI 行为，默认关闭，不进入备份。 */
  public static final String KEY_HIDE_FROM_RECENTS = "hide_from_recents";

  /** 隐藏后台严格模式（实验）：离开应用时结束 UI 任务，让当前卡片也不再保留；默认关闭。 */
  public static final String KEY_HIDE_RECENTS_STRICT = "hide_recents_strict";

  /** 任务状态上岛（Android 16 实时活动 / promoted ongoing），默认开启。 */
  public static final String KEY_TASK_ISLAND = "task_island";

  /** 岛上用系统计时器显示耗时，省掉 1Hz 重绘；默认关闭。 */
  public static final String KEY_TASK_ISLAND_CHRONOMETER = "task_island_chronometer";

  /** 仅内置 DSH 网页支持画中画，默认关闭。 */
  public static final String KEY_PICTURE_IN_PICTURE = "picture_in_picture";

  /** 本机设置页的明确选择；旧默认值和归档导入不能代替用户开启。 */
  public static final String KEY_PICTURE_IN_PICTURE_USER_CHOICE =
      "picture_in_picture_user_choice_v1";

  public static final String KEY_PICTURE_IN_PICTURE_LAYOUT = "picture_in_picture_layout";

  /** 桌面图标启动后进入的页面（main / web），默认 main；仅本机，不进入任何备份。 */
  public static final String KEY_ENTRY_TARGET = "entry_target_v1";

  /** 最近一次已核验网页上报的背景色，供直启加载页衔接 DSH 主题；仅本机。 */
  public static final String KEY_ENTRY_WEB_BACKGROUND = "entry_web_background_v1";

  /** 用户最近一次离开应用时停在 Web（true）还是原生页面；只用于系统回收后的恢复去向，不进备份。 */
  public static final String KEY_ENTRY_LAST_WEB = "entry_last_foreground_web_v1";

  /** 备份是否包含 API key。 */
  public static final String KEY_BACKUP_KEY = "backup_key";

  /** 后台服务：开机自启（本机偏好，新安装默认开启、可关闭，不进入备份）。 */
  public static final String KEY_BACKGROUND_START_ON_BOOT = "background_start_on_boot_v1";

  /** 后台服务：看门狗 limitado com backoff（本机偏好，默认关闭，不进入备份）。 */
  public static final String KEY_BACKGROUND_WATCHDOG = "background_watchdog_v1";

  /** Boot ARM 挂起：BOOT_COMPLETED 已授权，待下一次可见启动消费。 */
  public static final String KEY_BACKGROUND_BOOT_ARMED = "background_boot_armed_v1";

  /** 看门狗已提交的自动重启次数（本机，不进入备份）。 */
  public static final String KEY_BACKGROUND_WATCHDOG_ATTEMPTS = "background_watchdog_attempts_v1";

  /** 看门狗上次自动重启的 elapsedRealtime（本机，不进入备份）。 */
  public static final String KEY_BACKGROUND_WATCHDOG_LAST_RESTART =
      "background_watchdog_last_restart_v1";

  /** Geração do controller dos attempts（start manual = nova geração，预算清零）。 */
  public static final String KEY_BACKGROUND_WATCHDOG_GENERATION =
      "background_watchdog_generation_v1";

  /** 局域网访问开关。 */
  public static final String KEY_LAN_MODE = "lan_mode";

  /** 局域网桥凭据（256-bit，等长比对，v2 键名）。 */
  public static final String KEY_LAN_TOKEN_V2 = "lan_token_v2";

  /**
   * 记住设备配对（opt-in，默认关闭）：开启后每次密码登录都会配对该设备，
   * 90 天内重启免密码；关闭则只签发浏览器会话 cookie。会话 cookie 始终随
   * dsh 代次失效；配对跨重启有效，改密码或关选项即整体撤销。
   */
  public static final String KEY_LAN_REMEMBER = "lan_remember_devices";

  /**
   * LAN 显式开通的同意版本（整数；当前见 LanConsent.CURRENT_REVISION）。
   * 只由主动打开写入；旧版本遗留的开关无此值时视为未开通。本机私有，不进备份、不导入。
   */
  public static final String KEY_LAN_CONSENT_REV = "lan_consent_rev";

  /**
   * 全局 LAN 服务策略："password"（默认，连接需密码/配对）或 "open"
   *（所有接口免密码，需经显式确认才可开启）。本机私有，不进备份。
   */
  public static final String KEY_LAN_POLICY = "lan_policy";

  /**
   * 按接口例外（每行 "接口名=模式"，模式 inherit/password/open/off）。
   * 无记录的接口（含将来出现的新接口）沿用全局策略。本机私有，不进备份。
   */
  public static final String KEY_LAN_IFACE_MODES = "lan_iface_modes";

  /**
   * 按接口授权的主机名（每行 "接口名=名1,名2"，须显式配置；默认空即仅数字 IP）。
   * 只做严格语法归一化比较，永不做 DNS 解析、不从请求推断。本机私有，不进备份。
   */
  public static final String KEY_LAN_HOSTNAMES = "lan_hostnames";

  /**
   * 已配对设备库（salt+hash only，永不含 secret 明文）。本机私有，不进任何备份；
   * 换密码或关记住设备即清空。重启后凭配对免密码换取新会话 cookie。
   */
  public static final String KEY_LAN_PAIRINGS = "lan_paired_devices_v1";

  /**
   * Fork 范围标记（整数 1）：记录“全新安装默认已裁定”。只由首次运行写入；
   * 升级/恢复/损坏一律不得据此开启 LAN。本机私有，不进备份、不导入。
   */
  public static final String KEY_LAN_SCOPE_V = "lan_scope_v";

  /** 容器运行时：proroot / proot。 */
  public static final String KEY_CONTAINER_RUNTIME = "container_runtime";

  /** 历史自动备份键，仅供升级时移除。 */
  public static final String KEY_AUTO_BACKUP = "auto_backup_launches";

  /** 默认工作目录（guest 路径；SIG 共享根，与 SIG-Harness 同串）。 */
  public static final String DEFAULT_WORKDIR = "/storage/emulated/0/Projetos";
}
