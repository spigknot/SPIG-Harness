package com.deepseekharness.app.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import com.deepseekharness.app.R;
import com.deepseekharness.app.util.UiText;

/**
 * 持久标签栏（纯视觉）：复刻旧 SIG Harness 的 HarnessTabs 顶栏（48dp 横排条 + 1dp 分隔线，
 * 标签高 44dp、圆角涟漪填充、选中态仅靠底色与文字对比），但不持有任何业务状态。
 *
 * <p>调用方在每次重绘时 {@link #clearTabs()} 后逐个 {@link #addTab}，最后 {@link #finishTabs()}
 * 收尾（把选中标签滚入可见区）。右侧常驻两个按钮：先是重新加载 {@code reload}，其右侧是溢出图标
 * 打开原生 PopupMenu（添加标签 / 设置，分别回调 {@code addTab} 与 {@code settings}）；没有独立的新增按钮。
 * 深色主题采用旧版原始暗色板，浅色主题使用 shell_* 语义色。
 * 标签区横向滚动，窄屏与平板共用同一套 dp 尺寸，选中标签在收尾时滚回视野。
 */
final class SigTabBar extends LinearLayout {

  private static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
  private static final Typeface REGULAR = Typeface.create("sans-serif", Typeface.NORMAL);

  private final HorizontalScrollView scroller;
  private final LinearLayout labels;
  private final int barColor;
  private final int selectedFill;
  private final int selectedText;
  private final int idleText;
  private final int lineColor;
  private final int iconColor;
  private TextView selectedView;

  SigTabBar(Context context, Runnable addTab, Runnable settings, Runnable reload) {
    super(context);
    setOrientation(VERTICAL);

    // 深色主题保持旧 SIG Harness 原始暗色板；浅色主题走 shell_* 语义色。
    int surface = context.getColor(R.color.shell_surface);
    boolean dark =
        0.299 * Color.red(surface) + 0.587 * Color.green(surface) + 0.114 * Color.blue(surface)
            < 0.35 * 255;
    barColor = dark ? Color.rgb(15, 20, 27) : surface;
    selectedFill = dark ? Color.rgb(28, 40, 71) : context.getColor(R.color.shell_accent_tonal);
    selectedText = dark ? Color.rgb(232, 238, 247) : context.getColor(R.color.shell_text);
    idleText = dark ? Color.rgb(196, 207, 222) : context.getColor(R.color.shell_text_secondary);
    lineColor = dark ? Color.rgb(34, 44, 59) : context.getColor(R.color.shell_line_strong);
    iconColor = dark ? Color.rgb(232, 238, 247) : context.getColor(R.color.shell_text);

    LinearLayout bar = new LinearLayout(context);
    bar.setOrientation(HORIZONTAL);
    bar.setGravity(Gravity.CENTER_VERTICAL);
    bar.setBackgroundColor(barColor);

    scroller = new HorizontalScrollView(context);
    scroller.setHorizontalScrollBarEnabled(false);
    labels = new LinearLayout(context);
    labels.setOrientation(HORIZONTAL);
    labels.setGravity(Gravity.CENTER_VERTICAL);
    labels.setPaddingRelative(dp(8), 0, dp(4), 0);
    scroller.addView(labels, new HorizontalScrollView.LayoutParams(-2, -1));
    bar.addView(scroller, new LinearLayout.LayoutParams(0, dp(48), 1f));

    bar.addView(iconButton(context, "↻", 23f, reload, "重新加载", "Reload"));
    bar.addView(overflowButton(context, addTab, settings));
    addView(bar, new LinearLayout.LayoutParams(-1, dp(48)));

    View divider = new View(context);
    divider.setBackgroundColor(lineColor);
    addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
  }

  void clearTabs() {
    labels.removeAllViews();
    selectedView = null;
  }

  void addTab(String label, boolean selected, Runnable select, Runnable longPress) {
    Context context = getContext();
    TextView tab = new TextView(context);
    tab.setText(label == null ? "" : label);
    tab.setTextSize(14f);
    tab.setTypeface(MEDIUM);
    tab.setTextColor(selected ? selectedText : idleText);
    tab.setGravity(Gravity.CENTER);
    tab.setSingleLine(true);
    tab.setEllipsize(TextUtils.TruncateAt.END);
    tab.setMinWidth(dp(68));
    tab.setMaxWidth(dp(180));
    tab.setPaddingRelative(dp(14), 0, dp(14), 0);
    tab.setIncludeFontPadding(false);
    tab.setSelected(selected);
    tab.setStateDescription(
        selected ? UiText.choose("已选中", "Selected") : UiText.choose("未选中", "Not selected"));
    tab.setContentDescription(tab.getText());
    tab.setBackground(
        ripple(
            selected ? selectedFill : Color.TRANSPARENT, 10f));
    tab.setFocusable(select != null);
    if (select != null) tab.setOnClickListener(v -> select.run());
    if (longPress != null) {
      tab.setLongClickable(true);
      tab.setOnLongClickListener(
          v -> {
            longPress.run();
            return true;
          });
    } else {
      tab.setLongClickable(false);
    }
    LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-2, dp(44));
    size.rightMargin = dp(4);
    labels.addView(tab, size);
    if (selected) selectedView = tab;
  }

  void finishTabs() {
    TextView target = selectedView;
    if (target == null) {
      scroller.scrollTo(0, 0);
      return;
    }
    scroller.post(
        () -> {
          if (selectedView == target)
            target.requestRectangleOnScreen(new Rect(0, 0, target.getWidth(), target.getHeight()));
        });
  }

  private TextView iconButton(
      Context context, String glyph, float sizeSp, Runnable action, String zh, String en) {
    TextView button = new TextView(context);
    button.setText(glyph);
    button.setTextSize(sizeSp);
    button.setTypeface(REGULAR);
    button.setIncludeFontPadding(false);
    button.setTextColor(iconColor);
    button.setGravity(Gravity.CENTER);
    button.setBackground(ripple(Color.TRANSPARENT, 28f));
    String description = UiText.choose(zh, en);
    button.setContentDescription(description);
    button.setTooltipText(description);
    button.setFocusable(true);
    if (action != null) {
      button.setOnClickListener(v -> action.run());
    } else {
      button.setEnabled(false);
      button.setAlpha(0.38f);
    }
    button.setLayoutParams(new LayoutParams(dp(48), dp(48)));
    return button;
  }

  /** 溢出按钮：点击打开原生 PopupMenu，含添加标签与设置两项。 */
  private TextView overflowButton(Context context, Runnable addTab, Runnable settings) {
    TextView button = iconButton(context, "⋮", 22f, null, "设置", "Settings");
    button.setEnabled(true);
    button.setAlpha(1f);
    button.setOnClickListener(
        anchor -> {
          PopupMenu popup = new PopupMenu(context, anchor);
          popup
              .getMenu()
              .add(0, 1, 0, UiText.choose("添加标签", "Add tab"))
              .setEnabled(addTab != null);
          popup
              .getMenu()
              .add(0, 2, 1, UiText.choose("设置", "Settings"))
              .setEnabled(settings != null);
          popup.setOnMenuItemClickListener(
              item -> {
                if (item.getItemId() == 1 && addTab != null) {
                  addTab.run();
                  return true;
                }
                if (item.getItemId() == 2 && settings != null) {
                  settings.run();
                  return true;
                }
                return false;
              });
          popup.show();
        });
    return button;
  }

  private RippleDrawable ripple(int fill, float radiusDp) {
    GradientDrawable content = round(fill, radiusDp);
    GradientDrawable mask = round(Color.WHITE, radiusDp);
    return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, mask);
  }

  private GradientDrawable round(int color, float radiusDp) {
    GradientDrawable drawable = new GradientDrawable();
    drawable.setColor(color);
    drawable.setCornerRadius(dp(radiusDp));
    return drawable;
  }

  private int dp(float value) {
    return Math.round(
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
  }
}
