package com.deepseekharness.app.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import com.deepseekharness.app.R;
import com.deepseekharness.app.util.PluginTaskTimeline;
import java.util.ArrayList;
import java.util.List;

/**
 * 插件页逐步骤耗时时间线：与启动页 {@link LaunchLogPanel} 的阶段列表保持同款视觉。
 *
 * <p>每个阶段占一行：左侧状态图标（运行中转圈 / 完成绿勾 / 失败红叉），中间阶段名称，右侧等宽毫秒计时，
 * 下方 3dp 占比条。新步骤出现时向下平滑淡入，上一行自动打勾并锁定毫秒数。
 */
public final class PluginTaskTimelineView extends LinearLayout {
  private static final long TICK_ANIMATED_MS = 50L;
  private static final long TICK_STATIC_MS = 250L;

  private static final class RowHolder {
    final LinearLayout root;
    final View divider;
    final FrameLayout iconHost;
    final TextView label;
    final TextView duration;
    final View barFill;
    final View barRest;
    final GradientDrawable barFillBg;
    PluginTaskTimeline.State renderedState;

    RowHolder(
        LinearLayout root,
        View divider,
        FrameLayout iconHost,
        TextView label,
        TextView duration,
        View barFill,
        View barRest,
        GradientDrawable barFillBg) {
      this.root = root;
      this.divider = divider;
      this.iconHost = iconHost;
      this.label = label;
      this.duration = duration;
      this.barFill = barFill;
      this.barRest = barRest;
      this.barFillBg = barFillBg;
    }
  }

  private final float density;
  private final List<RowHolder> holders = new ArrayList<>();
  private PluginTaskTimeline bound;
  private int renderedGeneration = -1;
  private boolean ticking;

  private final Runnable ticker =
      new Runnable() {
        @Override
        public void run() {
          if (!ticking || bound == null || !bound.isActive()) {
            ticking = false;
            return;
          }
          updateDurations(bound, SystemClock.elapsedRealtime());
          long interval =
              UiMotion.animationsEnabled(getContext()) ? TICK_ANIMATED_MS : TICK_STATIC_MS;
          postDelayed(this, interval);
        }
      };

  public PluginTaskTimelineView(Context context) {
    this(context, null);
  }

  public PluginTaskTimelineView(Context context, AttributeSet attrs) {
    super(context, attrs);
    density = context.getResources().getDisplayMetrics().density;
    setOrientation(VERTICAL);
  }

  public void render(PluginTaskTimeline timeline, long nowMs) {
    bound = timeline;
    if (timeline == null || timeline.isEmpty()) {
      stopTicker();
      removeAllViews();
      holders.clear();
      renderedGeneration = timeline == null ? -1 : timeline.generation();
      if (getVisibility() != GONE) setVisibility(GONE);
      return;
    }
    if (renderedGeneration != timeline.generation()) {
      removeAllViews();
      holders.clear();
      renderedGeneration = timeline.generation();
    }
    if (getVisibility() != VISIBLE) setVisibility(VISIBLE);

    List<PluginTaskTimeline.Step> steps = timeline.steps();
    boolean animate = UiMotion.animationsEnabled(getContext());
    for (int i = 0; i < steps.size(); i++) {
      PluginTaskTimeline.Step step = steps.get(i);
      if (i >= holders.size()) {
        RowHolder holder = createRow(i > 0);
        holders.add(holder);
        addView(holder.root, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        bindRowState(holder, step, false);
        if (animate) {
          holder.root.setAlpha(0f);
          holder.root.setTranslationY(-dp(6));
          holder
              .root
              .animate()
              .alpha(1f)
              .translationY(0f)
              .setDuration(180L)
              .setInterpolator(UiMotion.standard())
              .start();
        }
      } else {
        RowHolder holder = holders.get(i);
        if (holder.renderedState != step.state) bindRowState(holder, step, animate);
        if (!TextUtils.equals(holder.label.getText(), step.label)) holder.label.setText(step.label);
      }
    }
    updateDurations(timeline, nowMs);
    if (timeline.isActive()) startTicker();
    else stopTicker();
  }

  public void stopTicker() {
    ticking = false;
    removeCallbacks(ticker);
  }

  @Override
  protected void onDetachedFromWindow() {
    stopTicker();
    super.onDetachedFromWindow();
  }

  private void startTicker() {
    if (ticking) return;
    ticking = true;
    long interval = UiMotion.animationsEnabled(getContext()) ? TICK_ANIMATED_MS : TICK_STATIC_MS;
    postDelayed(ticker, interval);
  }

  private void updateDurations(PluginTaskTimeline timeline, long nowMs) {
    List<PluginTaskTimeline.Step> steps = timeline.steps();
    long total = Math.max(1L, timeline.totalDurationMs(nowMs));
    int count = Math.min(steps.size(), holders.size());
    for (int i = 0; i < count; i++) {
      PluginTaskTimeline.Step step = steps.get(i);
      RowHolder holder = holders.get(i);
      long durMs = step.durationMs(nowMs);
      String text = PluginTaskTimeline.formatDuration(durMs);
      if (!TextUtils.equals(holder.duration.getText(), text)) holder.duration.setText(text);
      float fraction = Math.max(0.03f, Math.min(1f, durMs / (float) total));
      LinearLayout.LayoutParams fillLp = (LinearLayout.LayoutParams) holder.barFill.getLayoutParams();
      LinearLayout.LayoutParams restLp = (LinearLayout.LayoutParams) holder.barRest.getLayoutParams();
      if (Math.abs(fillLp.weight - fraction) > 0.005f) {
        fillLp.weight = fraction;
        restLp.weight = 1f - fraction;
        holder.barFill.setLayoutParams(fillLp);
        holder.barRest.setLayoutParams(restLp);
      }
    }
  }

  private RowHolder createRow(boolean withDivider) {
    Context context = getContext();
    LinearLayout block = new LinearLayout(context);
    block.setOrientation(VERTICAL);

    View divider = new View(context);
    divider.setBackgroundColor(color(R.color.shell_line));
    LayoutParams divLp = new LayoutParams(LayoutParams.MATCH_PARENT, dp(1));
    divLp.bottomMargin = dp(6);
    divider.setVisibility(withDivider ? VISIBLE : GONE);
    block.addView(divider, divLp);

    LinearLayout line = new LinearLayout(context);
    line.setOrientation(HORIZONTAL);
    line.setGravity(Gravity.CENTER_VERTICAL);
    line.setPadding(0, dp(2), 0, dp(2));

    FrameLayout iconHost = new FrameLayout(context);
    line.addView(iconHost, new LayoutParams(dp(18), dp(18)));

    TextView label = new TextView(context);
    label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
    label.setTextColor(color(R.color.shell_text));
    label.setSingleLine(true);
    label.setEllipsize(TextUtils.TruncateAt.END);
    label.setIncludeFontPadding(false);
    LayoutParams labelLp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
    labelLp.setMarginStart(dp(10));
    line.addView(label, labelLp);

    TextView duration = new TextView(context);
    duration.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
    duration.setTypeface(Typeface.MONOSPACE);
    duration.setFontFeatureSettings("tnum");
    duration.setIncludeFontPadding(false);
    LayoutParams durLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
    durLp.setMarginStart(dp(10));
    line.addView(duration, durLp);

    block.addView(line, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

    LinearLayout track = new LinearLayout(context);
    track.setOrientation(HORIZONTAL);
    GradientDrawable trackBg = new GradientDrawable();
    trackBg.setCornerRadius(dp(3));
    trackBg.setColor(color(R.color.shell_line));
    track.setBackground(trackBg);
    track.setClipToOutline(true);
    track.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);

    View fill = new View(context);
    GradientDrawable fillBg = new GradientDrawable();
    fillBg.setCornerRadius(dp(3));
    fill.setBackground(fillBg);
    track.addView(fill, new LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.05f));

    View rest = new View(context);
    track.addView(rest, new LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.95f));

    LayoutParams barLp = new LayoutParams(LayoutParams.MATCH_PARENT, dp(3));
    barLp.topMargin = dp(4);
    barLp.bottomMargin = dp(6);
    barLp.setMarginStart(dp(28));
    block.addView(track, barLp);

    return new RowHolder(block, divider, iconHost, label, duration, fill, rest, fillBg);
  }

  private void bindRowState(RowHolder holder, PluginTaskTimeline.Step step, boolean animateSwap) {
    holder.renderedState = step.state;
    holder.label.setText(step.label);
    holder.label.setTextColor(
        color(
            step.state == PluginTaskTimeline.State.RUNNING
                ? R.color.shell_text
                : R.color.shell_text_secondary));
    holder.duration.setTextColor(color(durationTone(step.state)));
    holder.barFillBg.setColor(
        withAlpha(
            color(barTone(step.state)),
            step.state == PluginTaskTimeline.State.FAILED ? 0xCC : 0x8C));

    holder.iconHost.removeAllViews();
    View icon = buildStateIcon(step.state);
    holder.iconHost.addView(
        icon, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    if (animateSwap && step.state != PluginTaskTimeline.State.RUNNING) {
      icon.setAlpha(0f);
      icon.setScaleX(0.75f);
      icon.setScaleY(0.75f);
      icon.animate()
          .alpha(1f)
          .scaleX(1f)
          .scaleY(1f)
          .setDuration(140L)
          .setInterpolator(UiMotion.standard())
          .start();
    }
  }

  private View buildStateIcon(PluginTaskTimeline.State state) {
    Context context = getContext();
    if (state == PluginTaskTimeline.State.RUNNING) {
      ProgressBar spin = new ProgressBar(context, null, android.R.attr.progressBarStyleSmall);
      spin.setIndeterminate(true);
      spin.setIndeterminateTintList(ColorStateList.valueOf(color(R.color.shell_accent)));
      spin.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
      return spin;
    }
    int res;
    int fg;
    int bg;
    if (state == PluginTaskTimeline.State.FAILED) {
      res = R.drawable.ic_launch_log_bad;
      fg = R.color.shell_bad;
      bg = R.color.shell_bad_soft;
    } else if (state == PluginTaskTimeline.State.CANCELLED) {
      res = R.drawable.ic_launch_log_idle;
      fg = R.color.shell_text_muted;
      bg = R.color.shell_line_strong;
    } else {
      res = R.drawable.ic_launch_log_ok;
      fg = R.color.shell_good;
      bg = R.color.shell_good_soft;
    }
    ImageView view = new ImageView(context);
    view.setImageResource(res);
    view.setImageTintList(ColorStateList.valueOf(color(fg)));
    view.setPadding(dp(3), dp(3), dp(3), dp(3));
    GradientDrawable circle = new GradientDrawable();
    circle.setShape(GradientDrawable.OVAL);
    circle.setColor(color(bg));
    view.setBackground(circle);
    view.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    return view;
  }

  private static int durationTone(PluginTaskTimeline.State state) {
    return switch (state) {
      case RUNNING -> R.color.shell_accent;
      case FAILED -> R.color.shell_bad;
      default -> R.color.shell_text_muted;
    };
  }

  private static int barTone(PluginTaskTimeline.State state) {
    return switch (state) {
      case RUNNING -> R.color.shell_accent;
      case FAILED -> R.color.shell_bad;
      case CANCELLED -> R.color.shell_text_muted;
      case DONE -> R.color.shell_good;
    };
  }

  private int color(int res) {
    return getContext().getColor(res);
  }

  private int dp(int value) {
    return Math.round(value * density);
  }

  private static int withAlpha(int color, int alpha) {
    return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
  }
}
