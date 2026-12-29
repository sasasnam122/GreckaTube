package com.greckatube.app;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoRuntimeSettings;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoView;

/**
 * GreckaTube — минимальный браузер для YouTube на движке Gecko (GeckoView)
 * со встроенным uBlock Origin: одно окно, m.youtube.com, полный экран для видео.
 */
public class MainActivity extends Activity {
    private static final String TAG = "GreckaTube";
    private static final String START_URL = "https://m.youtube.com/";
    private static final String UBO_URI = "resource://android/assets/extensions/ublock_origin/";
    private static final String UBO_ID = "uBlock0@raymondhill.net";
    private static final String VBG_URI = "resource://android/assets/extensions/video_bg_play/";
    private static final String VBG_ID = "video-bg-play@timdream.org";

    private static GeckoRuntime sRuntime;

    private GeckoSession mSession;
    private GeckoView mGeckoView;
    private View mRoot;
    private boolean mCanGoBack = false;
    private boolean mFullScreen = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
        setContentView(R.layout.activity_main);
        mRoot = findViewById(R.id.root);
        mGeckoView = findViewById(R.id.geckoview);

        // Android 15+ принудительно включает edge-to-edge (targetSdk 35+), поэтому в обычном
        // режиме добавляем отступы под системные панели/вырез. На старых Android инсеты уже
        // учтены окном (decorFitsSystemWindows=true) и приходят нулевыми — двойного отступа нет.
        mRoot.setOnApplyWindowInsetsListener((v, insets) -> {
            if (mFullScreen) {
                v.setPadding(0, 0, 0, 0);
                return insets;
            }
            int left, top, right, bottom;
            if (Build.VERSION.SDK_INT >= 30) {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                left = bars.left;
                top = bars.top;
                right = bars.right;
                bottom = bars.bottom;
            } else {
                left = insets.getSystemWindowInsetLeft();
                top = insets.getSystemWindowInsetTop();
                right = insets.getSystemWindowInsetRight();
                bottom = insets.getSystemWindowInsetBottom();
            }
            v.setPadding(left, top, right, bottom);
            return insets;
        });

        if (sRuntime == null) {
            GeckoRuntimeSettings settings = new GeckoRuntimeSettings.Builder()
                    .consoleOutput(true)
                    .javaScriptEnabled(true)
                    .webManifest(true)
                    .build();
            sRuntime = GeckoRuntime.create(getApplicationContext(), settings);
        }

        mSession = new GeckoSession();
        mSession.setContentDelegate(new GeckoSession.ContentDelegate() {
            @Override
            public void onFullScreen(GeckoSession session, boolean fullScreen) {
                runOnUiThread(() -> setFullScreen(fullScreen));
            }
        });
        mSession.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override
            public void onCanGoBack(GeckoSession session, boolean canGoBack) {
                mCanGoBack = canGoBack;
            }
        });

        // Встроенный uBlock Origin (лежит в assets/extensions/ublock_origin)
        sRuntime.getWebExtensionController().ensureBuiltIn(UBO_URI, UBO_ID).accept(
                ext -> Log.i(TAG, "uBlock Origin ready: " + ext.id + " v" + ext.metaData.version),
                err -> Log.e(TAG, "uBlock Origin failed to load", err));

        // Video Background Play Fix (Mozilla, MIT): прячет от страницы уход в фон/блокировку экрана,
        // чтобы YouTube не ставил видео на паузу.
        sRuntime.getWebExtensionController().ensureBuiltIn(VBG_URI, VBG_ID).accept(
                ext -> Log.i(TAG, "Video Background Play Fix ready: " + ext.id + " v" + ext.metaData.version),
                err -> Log.e(TAG, "Video Background Play Fix failed to load", err));

        mSession.open(sRuntime);
        mSession.setActive(true);
        mGeckoView.setSession(mSession);
        mSession.loadUri(startUrl(getIntent()));
    }

    private static String startUrl(Intent intent) {
        if (intent != null && Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            String s = intent.getData().toString();
            if (s.startsWith("http://") || s.startsWith("https://")) return s;
        }
        return START_URL;
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && Intent.ACTION_VIEW.equals(intent.getAction()) && mSession != null) {
            mSession.loadUri(startUrl(intent));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Сессия всегда активна: видео и звук продолжаются в фоне.
        if (mSession != null) mSession.setActive(true);
        // Вернулись в приложение — foreground-сервис и wake lock больше не нужны.
        stopService(new Intent(this, PlaybackService.class));
    }

    @Override
    protected void onPause() {
        // Не вызываем setActive(false): иначе Gecko останавливает медиа при сворачивании/блокировке.
        // Поднимаем foreground-сервис с wake lock, чтобы система не усыпила процесс и Wi-Fi.
        // Если звук не играет, сервис сам остановится через полминуты (см. PlaybackService).
        if (!isFinishing()) {
            startPlaybackService();
        }
        super.onPause();
    }

    private void startPlaybackService() {
        Intent svc = new Intent(this, PlaybackService.class);
        if (Build.VERSION.SDK_INT >= 26) {
            startForegroundService(svc);
        } else {
            startService(svc);
        }
    }

    @Override
    protected void onDestroy() {
        stopService(new Intent(this, PlaybackService.class));
        if (mGeckoView != null) mGeckoView.releaseSession();
        if (mSession != null) mSession.close();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (mFullScreen && mSession != null) {
            mSession.exitFullScreen();
            return;
        }
        if (mCanGoBack && mSession != null) {
            mSession.goBack();
            return;
        }
        super.onBackPressed();
    }

    private void setFullScreen(boolean fullScreen) {
        if (mFullScreen == fullScreen) return;
        mFullScreen = fullScreen;
        if (fullScreen) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            hideSystemUi();
            if (mRoot != null) mRoot.setPadding(0, 0, 0, 0);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
            showSystemUi();
        }
        if (mRoot != null) mRoot.requestApplyInsets();
    }

    private void hideSystemUi() {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    private void showSystemUi() {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(true);
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.show(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_DEFAULT);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        }
    }
}
