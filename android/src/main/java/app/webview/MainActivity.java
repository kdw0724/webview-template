package app.webview;

import android.Manifest;
import android.app.Activity;
import android.app.DownloadManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Base64;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.MimeTypeMap;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.URLUtil;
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
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class MainActivity extends Activity {
    private static final int FILE_REQUEST = 1;
    private static final String CHANNEL = "default";
    // 내장 에셋은 file:// 대신 https 가상 주소로 제공해 fetch, 카메라, 위치가 그대로 동작한다
    private static final String ASSET_PREFIX = "file:///android_asset/";
    private static final String ASSET_HOST = "appassets.androidplatform.net";
    private static final boolean LOCAL = BuildConfig.URL.startsWith(ASSET_PREFIX);
    private static final String START_URL = LOCAL
            ? "https://" + ASSET_HOST + "/" + BuildConfig.URL.substring(ASSET_PREFIX.length()) : BuildConfig.URL;

    private final SparseArray<Runnable> pending = new SparseArray<>();
    private int nextRequest = 100;
    private WebView web;
    private View offline;
    private ClipboardManager clipboard;
    private ValueCallback<Uri[]> fileCallback;
    private Uri cameraUri;
    private boolean failed;
    private long lastBack = -2000;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        clipboard = getSystemService(ClipboardManager.class);
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "알림", NotificationManager.IMPORTANCE_DEFAULT));

        web = new WebView(this);
        web.setBackgroundColor(getColor(R.color.bg));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportZoom(false);
        s.setAllowFileAccess(false);
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new Chrome());
        web.addJavascriptInterface(new Bridge(), "Android");
        web.setDownloadListener((url, agent, disposition, mime, length) -> download(url, agent, disposition, mime));

        offline = offlineView();
        FrameLayout root = new FrameLayout(this);
        root.addView(web);
        root.addView(offline);
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets i = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(i.left, i.top, i.right, i.bottom);
                return WindowInsets.CONSUMED;
            });
        }
        setContentView(root);

        if (state == null || web.restoreState(state) == null) web.loadUrl(START_URL);
    }

    private View offlineView() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(getColor(R.color.bg));
        box.setClickable(true);
        TextView text = new TextView(this);
        text.setText("인터넷에 연결할 수 없습니다\n연결 상태를 확인한 뒤 다시 시도하세요");
        text.setTextColor(getColor(R.color.text));
        text.setTextSize(16);
        text.setGravity(Gravity.CENTER);
        text.setPadding(48, 0, 48, 48);
        Button retry = new Button(this);
        retry.setText("재시도");
        retry.setOnClickListener(v -> {
            failed = false;
            if (web.getUrl() == null) web.loadUrl(START_URL);
            else web.reload();
        });
        box.addView(text);
        box.addView(retry, new LinearLayout.LayoutParams(-2, -2));
        box.setVisibility(View.GONE);
        return box;
    }

    /* ---------- 생명주기·뒤로가기 ---------- */

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    @Override
    protected void onPause() {
        web.onPause();
        CookieManager.getInstance().flush();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
    }

    @Override
    protected void onDestroy() {
        ((FrameLayout) web.getParent()).removeView(web);
        web.destroy();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (offline.getVisibility() != View.VISIBLE && web.canGoBack()) {
            web.goBack();
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (now - lastBack < 2000) {
            finishAndRemoveTask();
            return;
        }
        lastBack = now;
        toast("한 번 더 누르면 종료됩니다");
    }

    /* ---------- 권한 ---------- */

    private boolean has(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private void withPermissions(Runnable after, String... permissions) {
        List<String> missing = new ArrayList<>();
        for (String p : permissions) if (!has(p)) missing.add(p);
        if (missing.isEmpty()) {
            after.run();
            return;
        }
        int code = nextRequest++;
        pending.put(code, after);
        requestPermissions(missing.toArray(new String[0]), code);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        Runnable after = pending.get(code);
        pending.remove(code);
        if (after != null) after.run();
    }

    private static boolean isAppOrigin(Uri uri) {
        Uri app = Uri.parse(START_URL);
        return app.getScheme().equals(uri.getScheme()) && app.getHost().equalsIgnoreCase(uri.getHost());
    }

    /* ---------- 파일 ---------- */

    private void chooseFile(String[] accept, boolean multiple, boolean capture) {
        Set<String> types = new LinkedHashSet<>();
        for (String group : accept) {
            for (String raw : group.split(",")) {
                String type = raw.trim().toLowerCase();
                if (type.startsWith(".")) type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(type.substring(1));
                if (type == null) type = "*/*";
                if (!type.isEmpty()) types.add(type);
            }
        }
        boolean image = types.isEmpty(), video = types.isEmpty();
        for (String t : types) {
            image |= t.startsWith("image/") || t.equals("*/*");
            video |= t.startsWith("video/") || t.equals("*/*");
        }

        List<Intent> cameras = new ArrayList<>();
        if (has(Manifest.permission.CAMERA)) {
            if (image) {
                try {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                    cameraUri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                } catch (RuntimeException e) {
                    cameraUri = null;
                }
                if (cameraUri != null) {
                    Intent photo = new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, cameraUri);
                    photo.setClipData(ClipData.newRawUri("", cameraUri));
                    photo.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                    cameras.add(photo);
                }
            }
            if (video) cameras.add(new Intent(MediaStore.ACTION_VIDEO_CAPTURE));
        }

        Intent intent;
        if (capture && !cameras.isEmpty()) {
            intent = cameras.get(0);
        } else {
            Intent pick = new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE);
            pick.setType(types.size() == 1 ? types.iterator().next() : "*/*");
            if (types.size() > 1) pick.putExtra(Intent.EXTRA_MIME_TYPES, types.toArray(new String[0]));
            pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple);
            intent = Intent.createChooser(pick, null);
            intent.putExtra(Intent.EXTRA_INITIAL_INTENTS, cameras.toArray(new Intent[0]));
        }
        try {
            startActivityForResult(intent, FILE_REQUEST);
        } catch (RuntimeException e) {
            finishChooser(null);
            toast("파일 선택기를 열 수 없습니다");
        }
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        if (code != FILE_REQUEST) return;
        List<Uri> uris = new ArrayList<>();
        if (result == RESULT_OK) {
            ClipData clip = data == null ? null : data.getClipData();
            if (clip != null) for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
            else if (data != null && data.getData() != null) uris.add(data.getData());
            if (uris.isEmpty() && cameraUri != null) uris.add(cameraUri);
        }
        finishChooser(uris.isEmpty() ? null : uris.toArray(new Uri[0]));
    }

    private void finishChooser(Uri[] uris) {
        boolean cameraUsed = uris != null && uris.length == 1 && uris[0].equals(cameraUri);
        if (cameraUri != null && !cameraUsed) getContentResolver().delete(cameraUri, null, null);
        cameraUri = null;
        if (fileCallback != null) fileCallback.onReceiveValue(uris);
        fileCallback = null;
    }

    private void withStorage(Runnable after) {
        if (Build.VERSION.SDK_INT >= 29) after.run();
        else withPermissions(after, Manifest.permission.WRITE_EXTERNAL_STORAGE);
    }

    private void download(String url, String agent, String disposition, String mime) {
        if (!URLUtil.isNetworkUrl(url)) {
            saveFromPage(url, URLUtil.guessFileName(url, disposition, mime));
            return;
        }
        withStorage(() -> {
            try {
                String name = URLUtil.guessFileName(url, disposition, mime);
                DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url))
                        .setMimeType(mime)
                        .addRequestHeader("User-Agent", agent)
                        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
                String cookie = CookieManager.getInstance().getCookie(url);
                if (cookie != null) request.addRequestHeader("Cookie", cookie);
                getSystemService(DownloadManager.class).enqueue(request);
                toast("다운로드를 시작했습니다");
            } catch (RuntimeException e) {
                toast("다운로드할 수 없습니다");
            }
        });
    }

    /** blob:, data: 주소는 DownloadManager가 받지 못하므로 페이지에서 읽어 saveFile로 넘긴다. */
    private void saveFromPage(String url, String name) {
        web.evaluateJavascript("fetch(" + JSONObject.quote(url) + ").then(r=>r.blob()).then(b=>{"
                + "const f=new FileReader();"
                + "f.onload=()=>Android.saveFile(" + JSONObject.quote(name) + ","
                + "b.type||'application/octet-stream',f.result.slice(f.result.indexOf(',')+1));"
                + "f.readAsDataURL(b)})", null);
    }

    private void writeDownload(String name, String mime, byte[] bytes) {
        try {
            String safeName = new File(name).getName();
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.DISPLAY_NAME, safeName);
                values.put(MediaStore.Downloads.MIME_TYPE, mime);
                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    out.write(bytes);
                }
            } else {
                File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                dir.mkdirs();
                try (OutputStream out = new FileOutputStream(new File(dir, safeName))) {
                    out.write(bytes);
                }
            }
            toast("다운로드 폴더에 저장했습니다");
        } catch (Exception e) {
            toast("파일을 저장할 수 없습니다");
        }
    }

    private void toast(String message) {
        runOnUiThread(() -> Toast.makeText(this, message, Toast.LENGTH_SHORT).show());
    }

    /* ---------- 웹뷰 ---------- */

    private class Client extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            if (!request.isForMainFrame() || isAppOrigin(uri)) return false;
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, uri));
            } catch (RuntimeException e) {
                toast("링크를 열 수 있는 앱이 없습니다");
            }
            return true;
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            return LOCAL && ASSET_HOST.equals(uri.getHost()) ? openAsset(uri.getPath()) : null;
        }

        private WebResourceResponse openAsset(String path) {
            String file = path == null ? "" : path.substring(Math.min(1, path.length()));
            if (file.isEmpty() || file.endsWith("/")) file += "index.html";
            String ext = file.substring(file.lastIndexOf('.') + 1).toLowerCase();
            String mime = ext.equals("js") || ext.equals("mjs") ? "text/javascript"
                    : ext.equals("json") ? "application/json"
                    : MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
            if (mime == null) mime = "application/octet-stream";
            boolean text = mime.startsWith("text/") || ext.equals("json") || ext.equals("svg");
            try {
                return new WebResourceResponse(mime, text ? "utf-8" : null, getAssets().open(file));
            } catch (IOException e) {
                return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null,
                        new ByteArrayInputStream(new byte[0]));
            }
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (!request.isForMainFrame()) return;
            failed = true;
            offline.setVisibility(View.VISIBLE);
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            if (!failed) offline.setVisibility(View.GONE);
        }

        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            recreate();
            return true;
        }
    }

    private class Chrome extends WebChromeClient {
        @Override
        public void onPermissionRequest(PermissionRequest request) {
            if (!isAppOrigin(request.getOrigin())) {
                request.deny();
                return;
            }
            List<String> needed = new ArrayList<>();
            for (String r : request.getResources()) {
                String p = permissionFor(r);
                if (p != null) needed.add(p);
            }
            withPermissions(() -> {
                List<String> granted = new ArrayList<>();
                for (String r : request.getResources()) {
                    String p = permissionFor(r);
                    if (p == null || has(p)) granted.add(r);
                }
                if (granted.isEmpty()) request.deny();
                else request.grant(granted.toArray(new String[0]));
            }, needed.toArray(new String[0]));
        }

        private String permissionFor(String resource) {
            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource)) return Manifest.permission.CAMERA;
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)) return Manifest.permission.RECORD_AUDIO;
            return null;
        }

        @Override
        public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
            if (!isAppOrigin(Uri.parse(origin))) {
                callback.invoke(origin, false, false);
                return;
            }
            withPermissions(() -> callback.invoke(origin, has(Manifest.permission.ACCESS_COARSE_LOCATION), false),
                    Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION);
        }

        @Override
        public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
            finishChooser(null);
            fileCallback = callback;
            String[] accept = params.getAcceptTypes();
            boolean multiple = params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE;
            boolean capture = params.isCaptureEnabled();
            withStorage(() -> withPermissions(() -> chooseFile(accept, multiple, capture), Manifest.permission.CAMERA));
            return true;
        }

        @Override
        public Bitmap getDefaultVideoPoster() {
            return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
        }
    }

    /* ---------- JS에서 window.Android로 호출 ---------- */

    private class Bridge {
        @JavascriptInterface
        public void closeApp() {
            runOnUiThread(MainActivity.this::finishAndRemoveTask);
        }

        @JavascriptInterface
        public void clearCache() {
            runOnUiThread(() -> web.clearCache(true));
        }

        @JavascriptInterface
        public void setKeepScreenOn(boolean on) {
            runOnUiThread(() -> {
                if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            });
        }

        @JavascriptInterface
        public void setClipboard(String text) {
            clipboard.setPrimaryClip(ClipData.newPlainText("", text));
        }

        @JavascriptInterface
        public String getClipboard() {
            ClipData clip = clipboard.getPrimaryClip();
            return clip == null || clip.getItemCount() == 0 ? ""
                    : String.valueOf(clip.getItemAt(0).coerceToText(MainActivity.this));
        }

        @JavascriptInterface
        public void saveFile(String name, String mime, String base64) {
            byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
            runOnUiThread(() -> withStorage(() -> new Thread(() -> writeDownload(name, mime, bytes)).start()));
        }

        @JavascriptInterface
        public void notify(String title, String body) {
            runOnUiThread(() -> {
                if (Build.VERSION.SDK_INT >= 33) withPermissions(() -> post(title, body), Manifest.permission.POST_NOTIFICATIONS);
                else post(title, body);
            });
        }

        private void post(String title, String body) {
            PendingIntent open = PendingIntent.getActivity(MainActivity.this, 0,
                    new Intent(MainActivity.this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
            getSystemService(NotificationManager.class).notify((int) SystemClock.elapsedRealtime(),
                    new Notification.Builder(MainActivity.this, CHANNEL)
                            .setSmallIcon(R.drawable.ic_fg)
                            .setContentTitle(title)
                            .setContentText(body)
                            .setContentIntent(open)
                            .setAutoCancel(true)
                            .build());
        }
    }
}
