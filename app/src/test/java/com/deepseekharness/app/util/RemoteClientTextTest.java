package com.deepseekharness.app.util;

import static org.junit.Assert.assertEquals;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** PT-BR isolado das telas remotas: overlay do fork, sem tocar o catálogo oficial. */
public class RemoteClientTextTest {

  @Before
  public void english() {
    UiText.setLanguage("en");
  }

  @After
  public void restore() {
    UiText.setLanguage("en");
  }

  @Test
  public void portugueseUsesForkOverlay() {
    UiText.setLanguage("pt");
    assertEquals("Adicionar aba", RemoteClientText.get("添加远程标签", "Add remote tab"));
    assertEquals("Local", RemoteClientText.get("本机", "Local"));
    assertEquals("DSH local", RemoteClientText.get("本机 DSH", "Local DSH"));
  }

  @Test
  public void portugueseFormatsWholeTemplate() {
    UiText.setLanguage("pt");
    assertEquals(
        "O serviço retornou HTTP 404",
        RemoteClientText.format("服务返回 HTTP %s", "Service returned HTTP %s", 404));
    assertEquals(
        "Falha na transferência do arquivo: 网页文件顺序错误. "
            + "Se a página oferecer Exportar/Salvar, use essa opção para gerar um link direto.",
        RemoteClientText.format(
            "网页文件传输失败：%s。若页面提供导出/保存，请用该选项生成直链后下载。",
            "Web file transfer failed: %s. If the page offers Export/Save, use it to get a direct link.",
            "网页文件顺序错误"));
  }

  @Test
  public void englishFallsBackToParams() {
    assertEquals("Add remote tab", RemoteClientText.get("添加远程标签", "Add remote tab"));
    assertEquals(
        "Service returned HTTP 500",
        RemoteClientText.format("服务返回 HTTP %s", "Service returned HTTP %s", 500));
  }

  @Test
  public void chineseReturnsOriginal() {
    UiText.setLanguage("zh");
    assertEquals("添加远程标签", RemoteClientText.get("添加远程标签", "Add remote tab"));
  }

  @Test
  public void portugueseWithoutOverlayEntryFallsBackToEnglish() {
    UiText.setLanguage("pt");
    assertEquals("Some future string", RemoteClientText.get("某未来文案", "Some future string"));
  }
}
