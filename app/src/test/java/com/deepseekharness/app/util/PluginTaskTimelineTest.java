package com.deepseekharness.app.util;

import static org.junit.Assert.*;

import org.junit.After;
import org.junit.Test;

public class PluginTaskTimelineTest {
  @After
  public void reset() {
    UiText.setLanguage("zh");
  }

  @Test
  public void renderMessageTranslatesNestedQueuedAndErrorPrefixes() {
    UiText.setLanguage("en");
    assertEquals(
        "Received and queued: Checking plugin versions…",
        PluginTaskTimeline.renderMessage("已接收，排队中：正在检查插件版本…"));
    assertEquals("Operation failed: Canceled", PluginTaskTimeline.renderMessage("操作失败：已取消"));
    assertEquals(
        "Operation failed: custom raw error",
        PluginTaskTimeline.renderMessage("操作失败：custom raw error"));
    assertEquals(
        "Downloading plugin and dependencies: Official npm registry",
        PluginTaskTimeline.renderMessage("正在下载插件及依赖：npm 官方源"));
    assertEquals(
        "Downloading plugin and dependencies: npmmirror registry",
        PluginTaskTimeline.renderMessage("正在下载插件及依赖：npmmirror 镜像"));
    assertEquals(
        "Plugin installed and enabled; start Web to use it",
        PluginTaskTimeline.renderMessage("插件已安装并启用；启动 Web 后即可使用"));

    UiText.setLanguage("pt");
    assertEquals(
        "Recebido e colocado na fila: Verificando versões de plugins…",
        PluginTaskTimeline.renderMessage("已接收，排队中：正在检查插件版本…"));
    assertEquals(
        "Transferindo plugin e dependências: Registro npm oficial",
        PluginTaskTimeline.renderMessage("正在下载插件及依赖：npm 官方源"));
    assertEquals(
        "Plugin instalado e ativado; inicie o Web para usá-lo",
        PluginTaskTimeline.renderMessage("插件已安装并启用；启动 Web 后即可使用"));
  }

  @Test
  public void advancesStepsRecordsMillisecondsAndLocksOnFinish() {
    UiText.setLanguage("en");
    PluginTaskTimeline timeline = new PluginTaskTimeline();
    timeline.begin(1000L);
    timeline.advance("已接收，排队中：正在检查插件版本…", 1000L);
    timeline.advance("已接收，排队中：正在检查插件版本…", 1025L);
    assertEquals(1, timeline.steps().size());
    assertEquals(PluginTaskTimeline.State.RUNNING, timeline.steps().get(0).state);
    assertEquals(40L, timeline.steps().get(0).durationMs(1040L));

    timeline.advance("正在读取版本信息…", 1120L);
    assertEquals(2, timeline.steps().size());
    assertEquals(PluginTaskTimeline.State.DONE, timeline.steps().get(0).state);
    assertEquals(120L, timeline.steps().get(0).durationMs(2000L));
    assertEquals("Reading version information…", timeline.steps().get(1).label);
    assertEquals(PluginTaskTimeline.State.RUNNING, timeline.steps().get(1).state);

    timeline.advance("本项变更已处理", 2370L);
    timeline.finish(true, false, 2450L);
    assertFalse(timeline.isActive());
    assertEquals(3, timeline.steps().size());
    assertEquals("120ms", PluginTaskTimeline.formatDuration(timeline.steps().get(0).durationMs(9999L)));
    assertEquals("1.3s", PluginTaskTimeline.formatDuration(timeline.steps().get(1).durationMs(9999L)));
    assertEquals("80ms", PluginTaskTimeline.formatDuration(timeline.steps().get(2).durationMs(9999L)));
    assertEquals(PluginTaskTimeline.State.DONE, timeline.steps().get(2).state);
    assertEquals(1450L, timeline.totalDurationMs(9999L));
  }
}
