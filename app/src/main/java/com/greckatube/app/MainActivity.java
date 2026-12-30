package com.greckatube.app;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.media.AudioManager;
import android.net.Uri;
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
import org.mozilla.geckoview.GeckoSessionSettings;
import org.mozilla.geckoview.GeckoView;

import java.util.List;

/**
 * GreckaTube — минимальный браузер для YouTube на движке Gecko (GeckoView)
 * со встроенным uBlock Origin: одно окно, полный экран для видео.
 *
 * Телефоны (smallest width < 600dp): m.youtube.com, мобильный User-Agent.
 * Планшеты (smallest width >= 600dp): www.youtube.com, десктопный User-Agent и viewport —
 * сетка видео и полноценная десктопная вёрстка.
 */
public class MainActivity extends Activity {
    private static final String TAG = "GreckaTube";
    private static final String START_URL_MOBILE = "https://m.youtube.com/";
    private static final String START_URL_DESKTOP = "https://www.youtube.com/";
    private static final int TABLET_MIN_WIDTH_DP = 600;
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
    private boolean mDesktopMode = false; // true на планшетах: десктопный YouTube
    private String mCurrentUrl = null;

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

        // Встроенный uBlock Origin (лежит в assets/extensions/ublock_origin)
        sRuntime.getWebExtensionController().ensureBuiltIn(UBO_URI, UBO_ID).accept(
                ext -> Log.i(TAG, "uBlock Origin ready: " + ext.id + " v" + ext.metaData.version),
                err -> Log.e(TAG, "uBlock Origin failed to load", err));

        // Video Background Play Fix (Mozilla, MIT): прячет от страницы уход в фон/блокировку экрана,
        // чтобы YouTube не ставил видео на паузу.
        sRuntime.getWebExtensionController().ensureBuiltIn(VBG_URI, VBG_ID).accept(
                ext -> Log.i(TAG, "Video Background Play Fix ready: " + ext.id + " v" + ext.metaData.version),
                err -> Log.e(TAG, "Video Background Play Fix failed to load", err));

        Configuration cfg = getResources().getConfiguration();
        mDesktopMode = isTabletMode(cfg);
        Log.i(TAG, "Mode: " + (mDesktopMode ? "tablet/desktop" : "phone/mobile")
                + " (smallestScreenWidthDp=" + cfg.smallestScreenWidthDp + ")");
        attachSession(startUrl(getIntent()));
    }

    private static boolean isTabletMode(Configuration cfg) {
        return cfg.smallestScreenWidthDp >= TABLET_MIN_WIDTH_DP;
    }

    /**
     * Создаёт (или пересоздаёт) GeckoSession под текущий режим: на планшете — десктопный
     * User-Agent и viewport, на телефоне — мобильные.
     */
    private void attachSession(String url) {
        if (mSession != null) {
            if (mGeckoView != null) mGeckoView.releaseSession();
            mSession.close();
            mSession = null;
        }

        GeckoSessionSettings.Builder sb = new GeckoSessionSettings.Builder();
        if (mDesktopMode) {
            sb.userAgentMode(GeckoSessionSettings.USER_AGENT_MODE_DESKTOP)
                    .viewportMode(GeckoSessionSettings.VIEWPORT_MODE_DESKTOP);
        } else {
            sb.userAgentMode(GeckoSessionSettings.USER_AGENT_MODE_MOBILE)
                    .viewportMode(GeckoSessionSettings.VIEWPORT_MODE_MOBILE);
        }

        GeckoSession session = new GeckoSession(sb.build());
        session.setContentDelegate(new GeckoSession.ContentDelegate() {
            @Override
            public void onFullScreen(GeckoSession s, boolean fullScreen) {
                runOnUiThread(() -> setFullScreen(fullScreen));
            }
        });
        session.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override
            public void onCanGoBack(GeckoSession s, boolean canGoBack) {
                mCanGoBack = canGoBack;
            }

            @Override
            public void onLocationChange(GeckoSession s, String location,
                                         List<GeckoSession.PermissionDelegate.ContentPermission> perms,
                                         Boolean hasUserGesture) {
                if (s == mSession && location != null) mCurrentUrl = location;
            }
        });
        session.open(sRuntime);
        session.setActive(true);

        mSession = session;
        mCurrentUrl = url;
        mGeckoView.setSession(session);
        session.loadUri(url);
    }

    /** Для планшета — www.youtube.com, для телефона — m.youtube.com; явные http(s)-ссылки сохраняются. */
    private String startUrl(Intent intent) {
        if (intent != null && Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            String s = intent.getData().toString();
            if (s.startsWith("http://") || s.startsWith("https://")) return normalizeUrl(s);
        }
        return mDesktopMode ? START_URL_DESKTOP : START_URL_MOBILE;
    }

    /** Меняет m.youtube.com <-> www.youtube.com в соответствии с текущим режимом. */
    private String normalizeUrl(String url) {
        try {
            Uri u = Uri.parse(url);
            String host = u.getHost();
            if (host == null) return url;
            if (mDesktopMode && "m.youtube.com".equalsIgnoreCase(host)) {
                return u.buildUpon().authority("www.youtube.com").build().toString();
            }
            if (!mDesktopMode && "www.youtube.com".equalsIgnoreCase(host)) {
                return u.buildUpon().authority("m.youtube.com").build().toString();
            }
        } catch (Exception ignored) {
        }
        return url;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        boolean desktop = isTabletMode(newConfig);
        if (desktop != mDesktopMode) {
            // Сменился класс устройства/окна (складной телефон, мультиокно, смена плотности):
            // пересоздаём сессию с новым UA/viewport, сохраняя адрес.
            mDesktopMode = desktop;
            Log.i(TAG, "Mode switched to " + (mDesktopMode ? "tablet/desktop" : "phone/mobile")
                    + " (smallestScreenWidthDp=" + newConfig.smallestScreenWidthDp + ")");
            if (mFullScreen) setFullScreen(false);
            String target = (mCurrentUrl != null && mCurrentUrl.startsWith("http"))
                    ? normalizeUrl(mCurrentUrl)
                    : (mDesktopMode ? START_URL_DESKTOP : START_URL_MOBILE);
            attachSession(target);
        }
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
        // Поднимаем foreground-сервис с wake lock, чтобы система не усыпила процесс и Wi-Fi,
        // только если звук действительно играет: при паузе из-за смены конфигурации/размера окна
        // (планшет, мультиокно, складной телефон) запускать FGS не нужно — меньше риск
        // ForegroundServiceDidNotStartInTimeException на медленных устройствах.
        if (!isFinishing() && isAudioPlaying()) {
            startPlaybackService();
        }
        super.onPause();
    }

    private boolean isAudioPlaying() {
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        return am != null && am.isMusicActive();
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
