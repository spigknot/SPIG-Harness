package com.deepseekharness.app.ui;

import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import com.deepseekharness.app.util.MicrophonePolicy;
import com.deepseekharness.app.util.RemoteClientEntry;
import com.deepseekharness.app.util.RemoteClientTabs;
import com.deepseekharness.app.util.RemoteClientText;
import com.deepseekharness.app.util.RemoteOriginPolicy;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Central remota: opção local encaminha ao portão upstream (MainActivity); abas
 * remotas nomeadas, persistidas e alternáveis sem iniciar/descompactar o DSH local.
 *
 * <p>Limites duros desta tela, auditáveis por grep:
 * <ul>
 *   <li>nenhuma referência a HarnessService / HarnessController / FirstRunWebStart /
 *       InstallPipeline — nenhum caminho de start/stop/extração existe aqui;
 *   <li>WebViews remotas sem bridges nativas (sem addJavascriptInterface, sem
 *       WebMessageListener persistente); upload pelo seletor Android, download pelo
 *       {@link RemoteClientDownloads};
 *   <li>cookies nunca copiados entre origens; CookieManager só lê o cookie do host
 *       do próprio download.
 * </ul>
 */
public class ClienteLauncherActivity extends AppCompatActivity {
  private RemoteClientTabs tabs;
  private SigShell shell;
  private FrameLayout pages;
  private final Map<String, RemotePage> open = new HashMap<>();
  private RemotePage current;
  private String currentKey = RemoteClientTabs.LOCAL_KEY;
  private View localPage;
  private int localCheck;
  private RemoteClientDownloads downloads;
  private BrowserMicrophone microphone;
  private File pendingStaged;
  private String pendingName = "download.bin";
  private String pendingMime = "application/octet-stream";

  private ValueCallback<Uri[]> pendingUpload;
  private WebView pendingUploadView;
  private String pendingUploadOrigin = "";

  private java.util.List<String> ownProviderAuthorities() {
    String pkg = getPackageName();
    return java.util.Arrays.asList(pkg + ".updates", pkg + ".documents", pkg + ".shizuku");
  }

  /**
   * Fail-closed: nenhuma autoridade dos providers deste app (estáticos + tudo que o
   * PackageManager resolver para o nosso pacote, ex. futuros providers) entra pelo
   * picker remoto nem recebe o download. userId@ é rejeitado sem interpretar.
   */
  private boolean isOwnProviderAuthority(String authority) {
    if (authority == null || authority.isEmpty() || authority.indexOf('@') >= 0) return true;
    for (String own : ownProviderAuthorities()) {
      if (authority.equalsIgnoreCase(own)) return true;
    }
    try {
      android.content.pm.ProviderInfo info =
          getPackageManager().resolveContentProvider(authority, 0);
      if (info != null
          && info.applicationInfo != null
          && getPackageName().equals(info.applicationInfo.packageName)) return true;
    } catch (RuntimeException denied) {
      return true;
    }
    return false;
  }

  private final ActivityResultLauncher<Intent> uploadPicker =
      registerForActivityResult(
          new ActivityResultContracts.StartActivityForResult(),
          result -> {
            ValueCallback<Uri[]> callback = pendingUpload;
            WebView owner = pendingUploadView;
            String origin = pendingUploadOrigin;
            pendingUpload = null;
            pendingUploadView = null;
            pendingUploadOrigin = "";
            if (callback == null || owner == null) return;
            // Commit só vale na aba atual e com a origem ainda corrente.
            if (!isCurrentPage(owner) || !RemoteOriginPolicy.sameOrigin(origin, owner.getUrl())) {
              callback.onReceiveValue(null);
              return;
            }
            Uri[] selected = null;
            if (result.getResultCode() == RESULT_OK && result.getData() != null) {
              selected = WebUploads.parseChooserResult(result.getResultCode(), result.getData());
              if (selected != null) {
                List<Uri> content = new ArrayList<>();
                for (Uri uri : selected) {
                  // Só content:// externo; nunca file:// nem provider deste app
                  // (.updates/.documents/.shizuku ou qualquer outro do pacote).
                  if (uri != null
                      && RemoteOriginPolicy.externalContentUri(
                              uri.toString(), ownProviderAuthorities())
                          != null
                      && !isOwnProviderAuthority(uri.getAuthority())) content.add(uri);
                }
                selected = content.isEmpty() ? null : content.toArray(new Uri[0]);
              }
            }
            callback.onReceiveValue(selected);
          });

  private final ActivityResultLauncher<Intent> savePicker =
      registerForActivityResult(
          new ActivityResultContracts.StartActivityForResult(),
          result -> {
            File staged = pendingStaged;
            pendingStaged = null;
            if (staged == null) return;
            if (result.getResultCode() == RESULT_OK
                && result.getData() != null
                && result.getData().getData() != null) {
              Uri destination = result.getData().getData();
              // Destino dentro dos providers do app (ex. árvore Linux via
              // .documents) nunca recebe o download; SAF normal segue igual.
              if (isOwnProviderAuthority(destination.getAuthority())) {
                staged.delete();
                toast(
                    RemoteClientText.get(
                        "不能保存到本应用的位置", "Cannot save into this app's own location."));
                return;
              }
              downloads.finishSave(
                  staged,
                  destination,
                  new RemoteClientDownloads.Listener() {
                    @Override
                    public void onStaged(File done, String name, String mime, long bytes) {
                      toast(RemoteClientText.get("已保存到所选位置", "Saved to the chosen location"));
                    }

                    @Override
                    public void onError(String message) {
                      toast(message);
                    }
                  });
            } else {
              staged.delete();
              toast(RemoteClientText.get("已取消保存", "Save canceled"));
            }
          });

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    // 只在可见的本机页检查既有会话。全新安装仍可直接打开远端标签。
    if (RemoteClientEntry.resolve(RemoteClientEntry.Trigger.CREATE)
        != RemoteClientEntry.Action.SHOW_CENTRAL) {
      finish();
      return;
    }
    downloads = new RemoteClientDownloads(this);
    microphone = new BrowserMicrophone(this, MicrophonePolicy::trustedRemoteOrigin);
    tabs = SigShell.load(this);
    String incoming = SigShell.centralKey(this, getIntent());
    if (savedInstanceState != null)
      currentKey = savedInstanceState.getString("cliente-selected", currentKey);
    pages = new FrameLayout(this);
    localPage =
        new SigLocalPanel(
            this,
            () -> {
              if (RemoteClientEntry.resolve(RemoteClientEntry.Trigger.LOCAL_TAP)
                  == RemoteClientEntry.Action.OPEN_MAIN)
                SigShell.local(this, com.deepseekharness.app.util.SigLocalFlow.Request.START);
            });
    pages.addView(localPage, new FrameLayout.LayoutParams(-1, -1));
    shell =
        new SigShell(
            this,
            pages,
            this::switchTab,
            () -> {
              if (SigShell.settings(this)) localCheck++;
            },
            () -> {
              if (current != null) current.reload();
              else SigShell.confirmRestart(this);
            });
    setContentView(shell);
    select(incoming == null ? currentKey : incoming);

    getOnBackPressedDispatcher()
        .addCallback(
            this,
            new OnBackPressedCallback(true) {
              @Override
              public void handleOnBackPressed() {
                if (current != null
                    && currentKey != null
                    && !RemoteClientTabs.LOCAL_KEY.equals(currentKey)
                    && current.web.canGoBack()) {
                  current.web.goBack();
                  return;
                }
                if (!RemoteClientTabs.LOCAL_KEY.equals(currentKey)) {
                  switchTab(SigShell.LOCAL);
                  return;
                }
                moveTaskToBack(true);
              }
            });
  }

  @Override
  protected void onSaveInstanceState(Bundle outState) {
    super.onSaveInstanceState(outState);
    outState.putString("cliente-selected", currentKey);
  }

  @Override
  protected void onDestroy() {
    if (pendingUpload != null) {
      pendingUpload.onReceiveValue(null);
      pendingUpload = null;
    }
    for (RemotePage page : open.values()) {
      try {
        page.audio.cancel();
        pages.removeView(page.root);
        page.web.destroy();
      } catch (RuntimeException ignored) {
      }
    }
    open.clear();
    if (microphone != null) microphone.close();
    if (downloads != null) downloads.close();
    super.onDestroy();
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    String incoming = SigShell.centralKey(this, intent);
    if (incoming != null) tabsChanged(incoming);
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (shell == null) return;
    tabsChanged(null);
    if (SigShell.LOCAL.equals(currentKey)) resumeLocal();
  }

  @Override
  protected void onPause() {
    localCheck++;
    super.onPause();
  }

  private void resumeLocal() {
    int check = ++localCheck;
    localPage.setVisibility(View.INVISIBLE);
    SigLocalSession.checkExisting(
        this,
        active -> {
          if (check != localCheck
              || !SigShell.LOCAL.equals(currentKey)
              || isFinishing()
              || isDestroyed()) return;
          if (!active
              || !SigShell.local(this, com.deepseekharness.app.util.SigLocalFlow.Request.SELECT))
            localPage.setVisibility(View.VISIBLE);
        });
  }

  String selectedTabKey() {
    return currentKey;
  }

  void tabsChanged(String incoming) {
    tabs = SigShell.load(this);
    for (String key : new ArrayList<>(open.keySet())) {
      if (tabs.tabs().stream().noneMatch(t -> key.equals(t.url()))) closePage(key);
    }
    String target = incoming == null ? currentKey : incoming;
    if (target.equals(currentKey) && (current != null || SigShell.LOCAL.equals(currentKey))) {
      shell.refresh(currentKey);
      return;
    }
    select(target);
  }

  private void switchTab(String key) {
    if (key.equals(currentKey)) return;
    select(key);
    if (SigShell.LOCAL.equals(currentKey)) resumeLocal();
  }

  private void select(String key) {
    tabs.select(key);
    currentKey = tabs.selectedKey();
    SigShell.save(this, tabs);
    // Trocar de aba cancela picker/download/microfone pendente: página em background não conclui nada.
    cancelFileSelection();
    if (downloads != null) downloads.cancel();
    if (current != null) {
      current.audio.cancel();
      current.root.setVisibility(View.GONE);
    }
    current = null;
    if (RemoteClientTabs.LOCAL_KEY.equals(currentKey)) {
      localPage.setVisibility(View.VISIBLE);
    } else {
      localPage.setVisibility(View.GONE);
      RemotePage page = open.get(currentKey);
      if (page == null) {
        page = new RemotePage(currentKey);
        open.put(currentKey, page);
        pages.addView(page.root, new FrameLayout.LayoutParams(-1, -1));
      }
      current = page;
      current.root.setVisibility(View.VISIBLE);
    }
    shell.refresh(currentKey);
  }

  private void closePage(String url) {
    RemotePage page = open.remove(url);
    if (page == null) return;
    if (current == page) current = null;
    if (pendingUploadView == page.web && pendingUpload != null) {
      pendingUpload.onReceiveValue(null);
      pendingUpload = null;
      pendingUploadView = null;
    }
    page.audio.cancel();
    downloads.cancel();
    pages.removeView(page.root);
    try {
      page.web.destroy();
    } catch (RuntimeException ignored) {
    }
  }

  /** Só a aba selecionada abre picker, recebe download e confirma resultado. */
  private boolean isCurrentPage(WebView view) {
    return view != null
        && current != null
        && current.web == view
        && getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
        && !isFinishing()
        && !isDestroyed();
  }

  private void cancelFileSelection() {
    if (pendingUpload != null) {
      pendingUpload.onReceiveValue(null);
      pendingUpload = null;
    }
    pendingUploadView = null;
    pendingUploadOrigin = "";
  }

  private void toast(String message) {
    Toast.makeText(this, message == null ? "" : message, Toast.LENGTH_LONG).show();
  }

  /** Commit de download só vale na aba atual e com a origem ainda corrente. */
  private RemoteClientDownloads.Listener guardedListener(RemotePage page) {
    return new RemoteClientDownloads.Listener() {
      @Override
      public void onStaged(File staged, String name, String mime, long bytes) {
        if (!isCurrentPage(page.web)
            || !RemoteOriginPolicy.sameOrigin(page.origin, page.web.getUrl())) {
          if (staged != null) staged.delete();
          return;
        }
        page.offerSave(staged, name, mime);
      }

      @Override
      public void onError(String message) {
        if (isCurrentPage(page.web)) toast(message);
      }
    };
  }

  private int dp(int value) {
    return Math.round(value * getResources().getDisplayMetrics().density);
  }

  // ---------------------------------------------------------- página remota

  private final class RemotePage {
    final String origin;
    final FrameLayout root;
    final WebView web;
    final WebViewMicrophone audio;
    final ProgressBar progress;
    final LinearLayout error;
    final TextView detail;

    RemotePage(String tabUrl) {
      this.origin = tabUrl;
      root = new FrameLayout(ClienteLauncherActivity.this);
      web = new WebView(ClienteLauncherActivity.this);
      LanguageController.reapplyResources(ClienteLauncherActivity.this);
      WebSettings settings = web.getSettings();
      settings.setJavaScriptEnabled(true);
      settings.setDomStorageEnabled(true);
      settings.setAllowFileAccess(false);
      // Paridade com o SIG: sem content:// geral; o item escolhido volta pelo picker com grant.
      settings.setAllowContentAccess(false);
      settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
      CookieManager.getInstance().setAcceptThirdPartyCookies(web, false);
      // Sem bridges nativas em URL remota: nenhum addJavascriptInterface,
      // nenhum WebMessageListener persistente, nenhum script de compatibilidade.
      root.addView(web, new FrameLayout.LayoutParams(-1, -1));

      progress =
          new ProgressBar(
              ClienteLauncherActivity.this, null, android.R.attr.progressBarStyleHorizontal);
      progress.setMax(100);
      root.addView(progress, new FrameLayout.LayoutParams(-1, dp(3), Gravity.TOP));

      error = new LinearLayout(ClienteLauncherActivity.this);
      error.setOrientation(LinearLayout.VERTICAL);
      error.setGravity(Gravity.CENTER);
      int pad = dp(22);
      error.setPadding(pad, pad, pad, pad);
      TextView title = new TextView(ClienteLauncherActivity.this);
      title.setText(RemoteClientText.get("无法打开此标签", "Cannot open this tab"));
      title.setTextSize(18f);
      title.setGravity(Gravity.CENTER);
      error.addView(title);
      detail = new TextView(ClienteLauncherActivity.this);
      detail.setGravity(Gravity.CENTER);
      detail.setPadding(0, dp(10), 0, dp(18));
      error.addView(detail);
      Button retry = new Button(ClienteLauncherActivity.this);
      retry.setText(RemoteClientText.get("重试", "Retry"));
      retry.setOnClickListener(v -> reload());
      error.addView(retry);
      error.setVisibility(View.GONE);
      root.addView(error, new FrameLayout.LayoutParams(-1, -1));
      audio =
          new WebViewMicrophone(
              microphone,
              web,
              () -> origin,
              () -> isCurrentPage(web) && error.getVisibility() != View.VISIBLE,
              MicrophonePolicy::trustedRemoteOrigin);

      web.setWebViewClient(
          new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
              audio.cancel();
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
              // Compat: mesma política do overload moderno; sem gesto, nunca abre
              // app externo — fora da origem bloqueia dentro da aba.
              if (!isCurrentPage(view)) return true;
              if (!RemoteOriginPolicy.legacyNavigationBlocked(origin, url)) return false;
              showError(
                  origin, RemoteClientText.get("已拦截此次站外跳转。", "Cross-origin navigation blocked."));
              return true;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
              if (!isCurrentPage(view)) return true;
              Uri target = request.getUrl();
              String scheme = target.getScheme();
              if (!("http".equals(scheme) || "https".equals(scheme))) return true;
              if (!request.isForMainFrame()) return false;
              RemoteOriginPolicy.Destination action =
                  RemoteOriginPolicy.navigationAction(origin, target.toString());
              if (action == RemoteOriginPolicy.Destination.INTERNAL) return false;
              if (action == RemoteOriginPolicy.Destination.EXTERNAL && request.hasGesture()) {
                try {
                  startActivity(new Intent(Intent.ACTION_VIEW, target));
                } catch (android.content.ActivityNotFoundException unavailable) {
                  toast(RemoteClientText.get("没有可用的浏览器", "No browser available."));
                }
              } else {
                showError(
                    target.getAuthority(),
                    RemoteClientText.get("已拦截此次站外跳转。", "Cross-origin navigation blocked."));
              }
              return true;
            }

            @Override
            public void onReceivedError(
                WebView view, WebResourceRequest request, WebResourceError failure) {
              if (request.isForMainFrame())
                showError(origin, String.valueOf(failure.getDescription()));
            }

            @Override
            public void onReceivedHttpError(
                WebView view, WebResourceRequest request, WebResourceResponse failure) {
              if (request.isForMainFrame()) showError(origin, "HTTP " + failure.getStatusCode());
            }
          });
      web.setWebChromeClient(
          new WebChromeClient() {
            @Override
            public void onPermissionRequest(PermissionRequest request) {
              audio.request(request);
            }

            @Override
            public void onPermissionRequestCanceled(PermissionRequest request) {
              audio.cancelled(request);
            }

            @Override
            public void onProgressChanged(WebView view, int value) {
              progress.setProgress(value);
              progress.setVisibility(value < 100 ? View.VISIBLE : View.GONE);
            }

            @Override
            public boolean onShowFileChooser(
                WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
              if (pendingUpload != null) {
                callback.onReceiveValue(null);
                return true;
              }
              // Só a aba atual, ainda na mesma origem, abre o seletor.
              if (!isCurrentPage(view) || !RemoteOriginPolicy.sameOrigin(origin, view.getUrl())) {
                callback.onReceiveValue(null);
                return true;
              }
              pendingUpload = callback;
              pendingUploadView = view;
              pendingUploadOrigin = origin;
              boolean multiple =
                  params != null && params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE;
              String[] types = params == null ? new String[0] : params.getAcceptTypes();
              Intent primary = WebUploadChooser.onlyImages(types) ? params.createIntent() : null;
              try {
                RecentsPrivacyGuard.launch(
                    uploadPicker, WebUploadChooser.intent(primary, multiple, types));
              } catch (RuntimeException first) {
                try {
                  RecentsPrivacyGuard.launch(
                      uploadPicker,
                      WebUploads.fallback(WebUploadChooser.intent(null, multiple, types)));
                } catch (RuntimeException second) {
                  pendingUpload = null;
                  pendingUploadView = null;
                  callback.onReceiveValue(null);
                  toast(
                      RemoteClientText.get(
                          "无法打开文件选择器，请启用系统文件应用",
                          "Could not open the file picker. Enable the system Files app."));
                }
              }
              return true;
            }
          });
      web.setDownloadListener(
          (dlUrl, userAgent, contentDisposition, mimeType, contentLength) -> {
            if (!isCurrentPage(web) || !RemoteOriginPolicy.sameOrigin(origin, web.getUrl())) return;
            String name = android.webkit.URLUtil.guessFileName(dlUrl, contentDisposition, mimeType);
            RemoteClientDownloads.Listener guarded = guardedListener(RemotePage.this);
            if (dlUrl.startsWith("blob:") || dlUrl.startsWith("data:")) {
              if (!RemoteOriginPolicy.pageDownload(origin, dlUrl)) return;
              downloads.blobDownload(web, origin, dlUrl, name, guarded);
              return;
            }
            downloads.httpDownload(origin, dlUrl, userAgent, mimeType, guarded);
          });
      web.loadUrl(origin);
    }

    void reload() {
      audio.cancel();
      error.setVisibility(View.GONE);
      if (web.getUrl() == null) web.loadUrl(origin);
      else web.reload();
    }

    private void showError(String host, CharSequence reason) {
      audio.cancel();
      detail.setText(host + "\n" + reason);
      error.setVisibility(View.VISIBLE);
    }

    private void offerSave(File staged, String name, String mime) {
      if (staged == null || !isCurrentPage(web)) {
        if (staged != null) staged.delete();
        return;
      }
      if (pendingStaged != null) {
        staged.delete();
        toast(RemoteClientText.get("请先完成当前保存", "Finish the current save first."));
        return;
      }
      pendingStaged = staged;
      pendingName = name == null ? "download.bin" : name;
      pendingMime = mime == null ? "application/octet-stream" : mime;
      try {
        RecentsPrivacyGuard.launch(
            savePicker, RemoteClientDownloads.saveIntent(pendingName, pendingMime));
      } catch (RuntimeException unavailable) {
        pendingStaged = null;
        staged.delete();
        toast(
            RemoteClientText.get(
                "无法打开保存位置选择器，请启用系统文件应用后重试",
                "Could not open the save-location picker. Enable the system Files app and retry."));
      }
    }
  }
}
