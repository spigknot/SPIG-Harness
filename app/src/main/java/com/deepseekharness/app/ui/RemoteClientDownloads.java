package com.deepseekharness.app.ui;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;
import android.webkit.WebMessage;
import android.webkit.WebMessagePort;
import android.webkit.WebView;
import com.deepseekharness.app.util.RemoteClientText;
import com.deepseekharness.app.util.RemoteOriginPolicy;
import com.deepseekharness.app.util.WebTransferPolicy;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/**
 * Download de aba remota: http(s) mesma-origem direto + blob via canal MessagePort
 * one-shot. Sem bridges nativas persistentes; cookie só da origem do download.
 */
final class RemoteClientDownloads {
  interface Listener {
    void onStaged(File staged, String name, String mime, long bytes);

    void onError(String message);
  }

  private static final int MAX_REDIRECTS = 3;

  private final Context app;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ExecutorService writer = Executors.newSingleThreadExecutor();
  private volatile boolean busy;
  private BlobSession blob;

  RemoteClientDownloads(Context context) {
    this.app = context.getApplicationContext();
  }

  boolean isBusy() {
    return busy;
  }

  void cancel() {
    BlobSession active = blob;
    blob = null;
    if (active != null)
      active.fail(com.deepseekharness.app.util.RemoteClientText.get("已取消", "Canceled"));
  }

  void close() {
    cancel();
    writer.shutdownNow();
  }

  /** Baixa http(s) da mesma origem da aba; redirects revalidados hop a hop. */
  void httpDownload(
      String tabOrigin, String url, String userAgent, String mime, Listener listener) {
    if (busy) {
      listener.onError(
          com.deepseekharness.app.util.RemoteClientText.get(
              "请先完成当前下载", "Finish the current download first."));
      return;
    }
    if (!RemoteOriginPolicy.downloadAllowed(tabOrigin, url)) {
      listener.onError(
          com.deepseekharness.app.util.RemoteClientText.get(
              "此下载不是当前远程服务的同源文件", "This download is not from the current remote service."));
      return;
    }
    busy = true;
    new Thread(
            () -> {
              File staged = null;
              try {
                String next = url;
                HttpURLConnection connection = null;
                InputStream input = null;
                try {
                  for (int redirects = 0; ; redirects++) {
                    if (!RemoteOriginPolicy.downloadAllowed(tabOrigin, next))
                      throw new IOException("下载跳转到了其他服务");
                    connection = (HttpURLConnection) new URL(next).openConnection();
                    connection.setInstanceFollowRedirects(false);
                    connection.setConnectTimeout(15000);
                    connection.setReadTimeout(30000);
                    connection.setRequestProperty("Accept-Encoding", "identity");
                    if (userAgent != null && !userAgent.isEmpty())
                      connection.setRequestProperty("User-Agent", userAgent);
                    // CookieManager guarda por host: só o cookie do host do hop viaja.
                    String cookie = CookieManager.getInstance().getCookie(next);
                    if (cookie != null && !cookie.isEmpty())
                      connection.setRequestProperty("Cookie", cookie);
                    int status = connection.getResponseCode();
                    if (status >= 300 && status <= 399) {
                      if (redirects >= MAX_REDIRECTS)
                        throw new IOException(
                            com.deepseekharness.app.util.RemoteClientText.get(
                                "下载重定向过多", "Too many download redirects."));
                      String location = connection.getHeaderField("Location");
                      String resolved = RemoteOriginPolicy.resolveRedirect(next, location);
                      if (resolved == null)
                        throw new IOException(
                            com.deepseekharness.app.util.RemoteClientText.get(
                                "下载跳转地址无效", "Invalid download redirect."));
                      next = resolved;
                      disconnect(connection);
                      connection = null;
                      continue;
                    }
                    if (status != 200)
                      throw new IOException(
                          com.deepseekharness.app.util.RemoteClientText.format(
                              "服务返回 HTTP %s", "Service returned HTTP %s", status));
                    long total = -1;
                    try {
                      total = Long.parseLong(connection.getHeaderField("Content-Length"));
                    } catch (Exception ignoredLength) {
                      total = -1;
                    }
                    input = connection.getInputStream();
                    staged = stage(input, total);
                    break;
                  }
                } finally {
                  closeQuietly(input);
                  disconnect(connection);
                }
                String name = WebTransferPolicy.fileName(guessName(url, null));
                String type = WebTransferPolicy.mimeType(mime);
                File ready = staged;
                main.post(
                    () -> {
                      busy = false;
                      listener.onStaged(ready, name, type, ready.length());
                    });
              } catch (Exception error) {
                if (staged != null) staged.delete();
                String detail =
                    error.getMessage() == null
                        ? error.getClass().getSimpleName()
                        : error.getMessage();
                main.post(
                    () -> {
                      busy = false;
                      listener.onError(detail);
                    });
              }
            },
            "remote-client-download")
        .start();
  }

  /**
   * Blob gerado pela UI de artefatos: canal único por download, mesmo protocolo do
   * fluxo local (asset blob.js só-leitura). Sem JavascriptInterface e sem listener
   * persistente. Falha é explícita, nunca silenciosa.
   */
  void blobDownload(
      WebView view, String tabOrigin, String blobUrl, String name, Listener listener) {
    if (busy) {
      listener.onError(
          com.deepseekharness.app.util.RemoteClientText.get(
              "请先完成当前下载", "Finish the current download first."));
      return;
    }
    if (!RemoteOriginPolicy.pageDownload(tabOrigin, blobUrl)
        || !RemoteOriginPolicy.sameOrigin(tabOrigin, view.getUrl())) {
      listener.onError(
          com.deepseekharness.app.util.RemoteClientText.get(
              "此文件不是当前远程页面的同源内容",
              "This file is not same-origin content of the current remote page."));
      return;
    }
    busy = true;
    try {
      String script = readAsset("web-integration/blob.js");
      BlobSession session = new BlobSession(view, tabOrigin, blobUrl, name, listener);
      blob = session;
      view.evaluateJavascript(
          script,
          ignored -> {
            if (blob != session || !RemoteOriginPolicy.sameOrigin(tabOrigin, view.getUrl())) {
              session.fail(
                  com.deepseekharness.app.util.RemoteClientText.get(
                      "网页已离开", "Navigated away from the page"));
              return;
            }
            WebMessagePort[] channel = view.createWebMessageChannel();
            session.port = channel[0];
            session.port.setWebMessageCallback(
                new WebMessagePort.WebMessageCallback() {
                  @Override
                  public void onMessage(WebMessagePort source, WebMessage message) {
                    if (blob != session || source != session.port) return;
                    String data = message.getData();
                    if (data == null || data.length() > 40000) {
                      session.fail(
                          com.deepseekharness.app.util.RemoteClientText.get(
                              "网页文件消息无效", "Invalid web file message"));
                      return;
                    }
                    writer.execute(() -> session.accept(source, data));
                  }
                });
            view.postWebMessage(
                new WebMessage("dsha-blob-port", new WebMessagePort[] {channel[1]}),
                Uri.parse(tabOrigin));
            try {
              session.port.postMessage(
                  new WebMessage(
                      new JSONObject().put("type", "blob").put("url", blobUrl).toString()));
            } catch (Exception e) {
              session.fail(
                  com.deepseekharness.app.util.RemoteClientText.get(
                      "网页文件传输失败", "Web file transfer failed"));
            }
            session.armTimeout();
          });
    } catch (Exception error) {
      busy = false;
      listener.onError(
          com.deepseekharness.app.util.RemoteClientText.get(
              "无法打开网页文件", "Could not open the web file"));
    }
  }

  // ---------------------------------------------------------- salvamento SAF

  static android.content.Intent saveIntent(String name, String mime) {
    return new android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT)
        .addCategory(android.content.Intent.CATEGORY_OPENABLE)
        .setType(mime == null || mime.isEmpty() ? "application/octet-stream" : mime)
        .putExtra(android.content.Intent.EXTRA_TITLE, name);
  }

  /** Grava o staging no destino do usuário e confere SHA-256 na releitura. */
  void finishSave(File staged, Uri destination, Listener listener) {
    new Thread(
            () -> {
              try {
                MessageDigest source = MessageDigest.getInstance("SHA-256");
                try (InputStream in = new FileInputStream(staged);
                    OutputStream out =
                        app.getContentResolver().openOutputStream(destination, "wt")) {
                  if (out == null) throw new IOException("无法写入所选位置");
                  byte[] buffer = new byte[65536];
                  int n;
                  while ((n = in.read(buffer)) != -1) {
                    out.write(buffer, 0, n);
                    source.update(buffer, 0, n);
                  }
                }
                MessageDigest check = MessageDigest.getInstance("SHA-256");
                long count = 0;
                try (InputStream in = app.getContentResolver().openInputStream(destination)) {
                  if (in == null) throw new IOException("保存后无法读取校验");
                  byte[] buffer = new byte[65536];
                  int n;
                  while ((n = in.read(buffer)) != -1) {
                    count += n;
                    check.update(buffer, 0, n);
                  }
                }
                if (count != staged.length()
                    || !MessageDigest.isEqual(source.digest(), check.digest()))
                  throw new IOException(
                      com.deepseekharness.app.util.RemoteClientText.get(
                          "文件未完整保存，请重试", "The file was not saved completely. Please try again."));
                final long verifiedBytes = count;
                staged.delete();
                main.post(() -> listener.onStaged(null, null, null, verifiedBytes));
              } catch (Exception error) {
                String detail =
                    error.getMessage() == null
                        ? error.getClass().getSimpleName()
                        : error.getMessage();
                main.post(() -> listener.onError(detail));
              }
            },
            "remote-client-save")
        .start();
  }

  // ---------------------------------------------------------- internos

  private File stage(InputStream input, long total) throws IOException {
    WebTransferPolicy.checkSize(0, total, WebTransferPolicy.DOWNLOAD_LIMIT, false);
    File dir = new File(app.getCacheDir(), "remote-downloads");
    if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("无法创建下载缓存");
    if (total > 0 && dir.getUsableSpace() < total + 16L * 1024 * 1024)
      throw new IOException("存储空间不足");
    File file = new File(dir, UUID.randomUUID() + ".part");
    long bytes = 0;
    try (InputStream in = input;
        FileOutputStream out = new FileOutputStream(file)) {
      byte[] buffer = new byte[65536];
      int n;
      while ((n = in.read(buffer)) != -1) {
        bytes += n;
        WebTransferPolicy.checkSize(bytes, total, WebTransferPolicy.DOWNLOAD_LIMIT, false);
        out.write(buffer, 0, n);
      }
      out.getFD().sync();
    } catch (IOException error) {
      file.delete();
      throw error;
    }
    WebTransferPolicy.checkSize(bytes, total, WebTransferPolicy.DOWNLOAD_LIMIT, true);
    return file;
  }

  private String readAsset(String path) throws IOException {
    try (InputStream in = app.getAssets().open(path);
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      byte[] chunk = new byte[4096];
      int n;
      while ((n = in.read(chunk)) != -1) out.write(chunk, 0, n);
      return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
  }

  private String guessName(String url, String disposition) {
    try {
      String guessed = android.webkit.URLUtil.guessFileName(url, disposition, null);
      if (guessed != null && !guessed.isEmpty()) return guessed;
    } catch (Exception ignored) {
    }
    return "download.bin";
  }

  private static void closeQuietly(InputStream in) {
    if (in == null) return;
    try {
      in.close();
    } catch (Exception ignored) {
    }
  }

  private static void disconnect(HttpURLConnection connection) {
    if (connection == null) return;
    try {
      connection.disconnect();
    } catch (Exception ignored) {
    }
  }

  private final class BlobSession {
    final WebView view;
    final String tabOrigin;
    final String blobUrl;
    final String name;
    final Listener listener;
    WebMessagePort port;
    final PipedOutputStream output = new PipedOutputStream();
    final PipedInputStream input;
    volatile IOException error;
    volatile boolean complete;
    volatile long last = android.os.SystemClock.elapsedRealtime();
    long bytes;
    int sequence;
    File staged;

    BlobSession(WebView view, String tabOrigin, String blobUrl, String name, Listener listener)
        throws IOException {
      this.view = view;
      this.tabOrigin = tabOrigin;
      this.blobUrl = blobUrl;
      this.name = WebTransferPolicy.fileName(name);
      this.listener = listener;
      PipedInputStream raw = new PipedInputStream(output, 65536);
      this.input = raw;
    }

    void armTimeout() {
      main.postDelayed(
          () -> {
            if (blob != this || complete || error != null) return;
            if (android.os.SystemClock.elapsedRealtime() - last > 30000)
              fail(
                  com.deepseekharness.app.util.RemoteClientText.get(
                      "网页文件传输超时", "Web file transfer timed out"));
            else armTimeout();
          },
          5000);
    }

    void accept(WebMessagePort source, String json) {
      try {
        JSONObject value = new JSONObject(json);
        String type = value.optString("type");
        last = android.os.SystemClock.elapsedRealtime();
        if (type.equals("chunk")) {
          if (value.getInt("sequence") != sequence++)
            throw new IOException(
                com.deepseekharness.app.util.RemoteClientText.get(
                    "网页文件顺序错误", "Web file chunks are out of order"));
          byte[] chunk =
              android.util.Base64.decode(value.getString("data"), android.util.Base64.NO_WRAP);
          bytes += chunk.length;
          WebTransferPolicy.checkSize(bytes, -1, WebTransferPolicy.DOWNLOAD_LIMIT, false);
          output.write(chunk);
          main.post(
              () -> {
                if (blob == this && port == source) {
                  try {
                    source.postMessage(new WebMessage("{\"type\":\"ack\"}"));
                  } catch (Exception e) {
                    fail(
                        com.deepseekharness.app.util.RemoteClientText.get(
                            "网页已关闭", "Web page closed"));
                  }
                }
              });
        } else if (type.equals("done")) {
          if (value.getLong("bytes") != bytes)
            throw new IOException(
                com.deepseekharness.app.util.RemoteClientText.get(
                    "网页文件不完整", "Incomplete web file"));
          complete = true;
          output.close();
          finish();
        } else if (type.equals("error")) {
          throw new IOException(
              value.optString(
                  "message",
                  com.deepseekharness.app.util.RemoteClientText.get(
                      "网页文件读取失败", "Could not read the web file")));
        } else {
          throw new IOException(
              com.deepseekharness.app.util.RemoteClientText.get(
                  "未知网页文件消息", "Unknown web file message"));
        }
      } catch (Exception failure) {
        fail(failure.getMessage());
      }
    }

    void finish() {
      writer.execute(
          () -> {
            try {
              File dir = new File(app.getCacheDir(), "remote-downloads");
              if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("无法创建下载缓存");
              staged = new File(dir, UUID.randomUUID() + ".part");
              try (InputStream in = input;
                  FileOutputStream out = new FileOutputStream(staged)) {
                byte[] buffer = new byte[65536];
                int n;
                while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
                out.getFD().sync();
              }
              WebTransferPolicy.checkSize(
                  staged.length(), bytes, WebTransferPolicy.DOWNLOAD_LIMIT, true);
              String type = WebTransferPolicy.mimeType(null);
              File ready = staged;
              main.post(
                  () -> {
                    if (blob == this) blob = null;
                    closePort();
                    busy = false;
                    listener.onStaged(ready, name, type, ready.length());
                  });
            } catch (Exception failure) {
              if (staged != null) staged.delete();
              fail(failure.getMessage());
            }
          });
    }

    void fail(String why) {
      String fallback =
          com.deepseekharness.app.util.RemoteClientText.get("网页文件传输失败", "Web file transfer failed");
      error = new IOException(why == null ? fallback : why);
      try {
        output.close();
      } catch (IOException ignored) {
      }
      closePort();
      main.post(
          () -> {
            if (blob == this) blob = null;
            busy = false;
            // Alternativa explícita: blob é renderer-local; pedir Exportar na página
            // gera link http da mesma origem, que baixa pelo caminho direto.
            // Texto inteiro formatado com a msg: sem concatenação de fragmentos.
            String detail = error.getMessage() == null ? fallback : error.getMessage();
            listener.onError(
                com.deepseekharness.app.util.RemoteClientText.format(
                    "网页文件传输失败：%s。若页面提供导出/保存，请用该选项生成直链后下载。",
                    "Web file transfer failed: %s. If the page offers Export/Save, use it to get a direct link.",
                    detail));
          });
    }

    private void closePort() {
      WebMessagePort current = port;
      port = null;
      if (current == null) return;
      main.post(
          () -> {
            try {
              current.close();
            } catch (Exception ignored) {
            }
          });
    }
  }
}
