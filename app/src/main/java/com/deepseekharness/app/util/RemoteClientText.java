package com.deepseekharness.app.util;

import java.util.HashMap;
import java.util.Map;

/**
 * PT-BR isolado das telas remotas (camada do fork): sem tocar o catálogo oficial.
 *
 * <p>Só o idioma pt consulta este mapa; demais idiomas seguem o UiText oficial
 * (zh direto, en por parâmetro, demais pelo dicionário oficial).
 */
public final class RemoteClientText {
  private RemoteClientText() {}

  private static final Map<String, String> PT = buildPt();

  public static String get(String chinese, String english) {
    if (UiLanguagePreference.PT.equals(UiText.language())) {
      String translated = PT.get(chinese);
      if (translated != null) return translated;
    }
    return UiText.choose(chinese, english);
  }

  public static String format(String chineseTemplate, String englishTemplate, Object... args) {
    String pattern;
    if (UiLanguagePreference.PT.equals(UiText.language())) {
      pattern = PT.getOrDefault(chineseTemplate, englishTemplate);
    } else {
      pattern = UiText.choose(chineseTemplate, englishTemplate);
    }
    return String.format(java.util.Locale.ROOT, pattern, args);
  }

  private static Map<String, String> buildPt() {
    Map<String, String> map = new HashMap<>();
    map.put("本机 DSH", "DSH local");
    map.put(
        "本机走现有入口与维护门禁；此页不启动、不解压任何环境。",
        "O local usa a entrada e a manutenção existentes; esta tela nunca inicia nem descompacta nada.");
    map.put("打开本机（经 upstream 门禁）", "Abrir local (via portão upstream)");
    map.put("远程标签页在此切换，不会触动本机。", "As abas remotas alternam aqui sem tocar no local.");
    map.put("本机", "Local");
    map.put("添加远程标签", "Adicionar aba");
    map.put("标签名", "Nome da aba");
    map.put("地址（例：192.168.1.50:3080）", "Endereço (ex.: 192.168.1.50:3080)");
    map.put("编辑远程标签", "Editar aba");
    map.put("请输入标签名", "Informe um nome para a aba.");
    map.put(
        "用 HTTP/HTTPS 并注明端口（例：192.168.1.50:3080）。",
        "Use HTTP/HTTPS e informe a porta (ex.: 192.168.1.50:3080).");
    map.put("地址无效或已存在", "Endereço inválido ou já existe.");
    map.put("删除", "Excluir");
    map.put("无法打开此标签", "Não foi possível abrir esta aba.");
    map.put("重试", "Repetir");
    map.put("没有可用的浏览器", "Nenhum navegador disponível.");
    map.put("已拦截此次站外跳转。", "Navegação para outra origem bloqueada.");
    map.put("请先完成当前保存", "Conclua o salvamento atual primeiro.");
    map.put("已保存到所选位置", "Salvo no local escolhido.");
    map.put("已取消保存", "Salvamento cancelado");
    map.put(
        "无法打开文件选择器，请启用系统文件应用",
        "Não foi possível abrir o seletor de arquivos. Ative o app de Arquivos do sistema.");
    map.put(
        "无法打开保存位置选择器，请启用系统文件应用后重试",
        "Não foi possível abrir o seletor de destino. Ative o app de Arquivos do sistema e tente de novo.");
    map.put("不能保存到本应用的位置", "Não é possível salvar dentro do próprio app.");
    map.put("请先完成当前下载", "Conclua o download atual primeiro.");
    map.put("此下载不是当前远程服务的同源文件", "Este download não é do serviço remoto atual.");
    map.put("下载跳转到了其他服务", "O download redirecionou para outro serviço.");
    map.put("下载重定向过多", "Redirecionamentos demais.");
    map.put("下载跳转地址无效", "Redirecionamento de download inválido.");
    map.put("服务返回 HTTP %s", "O serviço retornou HTTP %s");
    map.put("网页已离开", "Saiu da página");
    map.put("网页文件传输失败", "Falha na transferência do arquivo");
    map.put("无法打开网页文件", "Não foi possível abrir o arquivo");
    map.put(
        "此文件不是当前远程页面的同源内容", "Este arquivo não é conteúdo de mesma origem da página remota atual.");
    map.put("网页文件消息无效", "Mensagem inválida");
    map.put("网页文件顺序错误", "Ordem dos blocos inválida");
    map.put("网页文件不完整", "Arquivo incompleto");
    map.put("网页文件读取失败", "Não foi possível ler o arquivo");
    map.put("未知网页文件消息", "Mensagem desconhecida");
    map.put("网页文件传输超时", "A transferência do arquivo expirou");
    map.put("网页已关闭", "Página fechada");
    map.put("已取消", "Cancelado");
    map.put("存储空间不足", "Armazenamento insuficiente");
    map.put("无法创建下载缓存", "Não foi possível criar o cache de download");
    map.put("无法写入所选位置", "Não foi possível gravar no local escolhido");
    map.put("保存后无法读取校验", "Não foi possível reler o arquivo salvo para verificação");
    map.put("文件未完整保存，请重试", "O arquivo não foi salvo por completo. Tente de novo.");
    map.put(
        "网页文件传输失败：%s。若页面提供导出/保存，请用该选项生成直链后下载。",
        "Falha na transferência do arquivo: %s. Se a página oferecer Exportar/Salvar, use essa opção para gerar um link direto.");
    return map;
  }
}
