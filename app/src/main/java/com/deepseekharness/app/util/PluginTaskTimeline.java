package com.deepseekharness.app.util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 插件任务的逐步骤时间线状态机（纯逻辑，零 Android 依赖）。
 *
 * <p>记录每一次插件任务（如检查更新、安装、启停）的各个阶段：新阶段到来时结束上一阶段并锁定耗时，
 * 随后在下一行开始新阶段并实时计时，视觉与启动页 {@code LaunchLogPanel} 的阶段时间线保持一致。
 */
public final class PluginTaskTimeline {
  public enum State {
    RUNNING,
    DONE,
    FAILED,
    CANCELLED
  }

  public static final class Step {
    public final String label;
    public final long startMs;
    public long endMs;
    public State state;

    Step(String label, long startMs) {
      this.label = label;
      this.startMs = startMs;
      this.endMs = -1L;
      this.state = State.RUNNING;
    }

    public long durationMs(long nowMs) {
      long end = endMs >= 0L ? endMs : Math.max(startMs, nowMs);
      return Math.max(0L, end - startMs);
    }
  }

  private static final String[] NESTED_PREFIXES = {
    "已接收，排队中：",
    "正在下载插件及依赖：",
    "插件操作结果待核验；未自动重放：",
    "部分完成：\n",
    "安装失败：\n",
    "操作失败："
  };

  private final List<Step> steps = new ArrayList<>();
  private long startedAtMs = -1L;
  private long endedAtMs = -1L;
  private boolean active;
  private int generation;

  /**
   * 渲染插件状态文案：若外层是已知包装前缀（如「已接收，排队中：」），先翻译内层已知进度文案，
   * 再走 {@link UiStateText#render(String)} 翻译外层模板，避免出现中英混排。
   */
  public static String renderMessage(String raw) {
    if (raw == null || raw.isEmpty()) return "";
    for (String prefix : NESTED_PREFIXES) {
      if (raw.startsWith(prefix)) {
        String inner = raw.substring(prefix.length());
        String renderedInner = inner.isEmpty() ? "" : UiStateText.render(inner);
        return UiStateText.render(prefix + renderedInner);
      }
    }
    return UiStateText.render(raw);
  }

  /** 与启动页一致的耗时格式：< 1s 显示整数毫秒（如 42ms），≥ 1s 显示一位小数秒（如 1.3s）。 */
  public static String formatDuration(long ms) {
    if (ms < 0L) return "";
    return ms >= 1000L
        ? String.format(Locale.ROOT, "%.1fs", ms / 1000.0)
        : String.format(Locale.ROOT, "%dms", ms);
  }

  public void begin(long nowMs) {
    steps.clear();
    startedAtMs = nowMs;
    endedAtMs = -1L;
    active = true;
    generation++;
  }

  public void advance(String rawMessage, long nowMs) {
    String label = renderMessage(rawMessage).trim();
    if (label.isEmpty()) return;
    if (!active) begin(nowMs);
    if (!steps.isEmpty()) {
      Step last = steps.get(steps.size() - 1);
      if (last.state == State.RUNNING && last.label.equals(label)) return;
      if (last.state == State.RUNNING) {
        last.endMs = Math.max(last.startMs, nowMs);
        last.state = State.DONE;
      }
    }
    long stepStart = steps.isEmpty() ? nowMs : Math.max(steps.get(steps.size() - 1).endMs, nowMs);
    steps.add(new Step(label, stepStart));
  }

  public void finish(boolean success, boolean cancelled, long nowMs) {
    if (!active && steps.isEmpty()) return;
    active = false;
    endedAtMs = startedAtMs >= 0L ? Math.max(startedAtMs, nowMs) : nowMs;
    State terminal = success ? State.DONE : cancelled ? State.CANCELLED : State.FAILED;
    for (int i = 0; i < steps.size(); i++) {
      Step step = steps.get(i);
      if (step.state == State.RUNNING) {
        step.endMs = Math.max(step.startMs, endedAtMs);
        step.state = i == steps.size() - 1 ? terminal : State.DONE;
      }
    }
  }

  public void clear() {
    steps.clear();
    startedAtMs = -1L;
    endedAtMs = -1L;
    active = false;
    generation++;
  }

  public boolean isEmpty() {
    return steps.isEmpty();
  }

  public boolean isActive() {
    return active;
  }

  public int generation() {
    return generation;
  }

  public long totalDurationMs(long nowMs) {
    if (steps.isEmpty() || startedAtMs < 0L) return 0L;
    long end = endedAtMs >= 0L ? endedAtMs : Math.max(startedAtMs, nowMs);
    return Math.max(1L, end - startedAtMs);
  }

  public List<Step> steps() {
    return Collections.unmodifiableList(steps);
  }
}
