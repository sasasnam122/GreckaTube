# GreckaTube 1.6

![Логотип GreckaTube](docs/logo.png)

Минимальный браузер «одно окно — YouTube» для Android на движке **GeckoView** (движок Firefox)
с **uBlock Origin 1.78.2** и **Video Background Play Fix 1.8.1** (Mozilla). Ни вкладок, ни адресной
строки, ни синхронизации — только `m.youtube.com`, полноэкранное видео и воспроизведение в фоне.

## Что внутри

```
GreckaTube/
  settings.gradle.kts, build.gradle.kts, gradle.properties, local.properties
  m2/                               локальный Maven-репозиторий с GeckoView 162 (aar + pom + module)
  GreckaTube-1.6.apk                 готовая подписанная сборка (98 МБ)
  app/
    build.gradle.kts                minSdk 26, compileSdk 37 (+ minor 2), targetSdk 37, только arm64-v8a
    greckatube.keystore              ключ подписи (пароль/alias: greckatube)
    src/main/AndroidManifest.xml
    src/main/java/com/greckatube/app/
      MainActivity.java             GeckoView + полноэкранный режим + запуск расширений
      PlaybackService.java          foreground-сервис воспроизведения (wake lock + Wi-Fi lock)
    src/main/res/...                тема, иконка, layout
    src/main/assets/extensions/ublock_origin/    uBlock Origin 1.78.2 (672 файла)
    src/main/assets/extensions/video_bg_play/    Video Background Play Fix 1.8.1 (Mozilla, MIT)
```

## Как работает

- `MainActivity` создаёт `GeckoRuntime` и один `GeckoSession`, кладёт его в `GeckoView` и открывает
  `https://m.youtube.com/` на телефоне или `https://www.youtube.com/` на планшете (см. «Планшеты»).
  Сессия всегда активна (`setActive(true)`), в `onPause` не усыпляется.
- **uBlock Origin** подключается как встроенное расширение:
  `ensureBuiltIn("resource://android/assets/extensions/ublock_origin/", "uBlock0@raymondhill.net")`.
- **Video Background Play Fix** (github.com/mozilla/video-bg-play, MIT) — встроенное расширение
  `video-bg-play@timdream.org`. Его content script на youtube.com:
  - через `document.wrappedJSObject` навсегда выставляет `document.hidden = false` и
    `document.visibilityState = 'visible'`;
  - глушит событие `visibilitychange` (capture + `stopImmediatePropagation`), чтобы плеер
    не узнал об уходе в фон/выключении экрана;
  - раз в ~60 с шлёт синтетические `keydown`/`keyup` (Alt), имитируя активность пользователя.
- **Фоновое воспроизведение.** При уходе приложения в фон/выключении экрана (`onPause`) и только
  если звук реально играет (`AudioManager.isMusicActive()`), запускается `PlaybackService` —
  foreground-сервис типа `mediaPlayback` с постоянным уведомлением. Он держит
  `PARTIAL_WAKE_LOCK` (`GreckaTube:playback`) и `WifiLock`, чтобы система не усыпила процесс и
  сеть. `startForeground()` вызывается уже в `onCreate` сервиса (запас по 5‑секундному таймауту
  системы). Сервис сам следит за звуком (раз в 10 с) и останавливается после ~30 с тишины.
  При возврате в приложение (`onResume`) сервис останавливается. При паузе без звука (смена
  конфигурации, мультиокно, смена размера окна) сервис не запускается.
- Полноэкранное видео: `ContentDelegate.onFullScreen` → скрываем системные панели и переводим
  экран в ландшафт; выход — «назад».
- `Back`: выход из полноэкрана → назад по истории → выход из приложения.
- Экран не гаснет, пока приложение на переднем плане (`FLAG_KEEP_SCREEN_ON`).
- Приложение принимает ссылки `youtube.com`, `m.youtube.com`, `youtu.be` (intent VIEW).

## Сборка

Нужны JDK 17+ (тестировалось на JBR 25 из Android Studio), Android SDK с
`platforms;android-37.2` и `build-tools;37.0.0`, Gradle 9.9.x (AGP 9.5.3).

```powershell
$env:JAVA_HOME      = 'C:\Program Files\Android\Android Studio\jbr'
$env:ANDROID_HOME   = "$env:LOCALAPPDATA\Android\Sdk"
cd GreckaTube
gradle assembleRelease
```

APK: `app/build/outputs/apk/release/app-release.apk` (98 МБ, только arm64-v8a).

### Важные грабли (уже учтены в build.gradle.kts)

- **GeckoView 162 требует `minSdk 26` и `compileSdk 37.2`** (см.
  `META-INF/com/android/build/gradle/aar-metadata.properties` в AAR).
- **AAPT по умолчанию игнорирует каталоги на `_`** (правило `<dir>_*` в ignoreAssetsPattern),
  из-за чего из APK пропадает `_locales` uBlock Origin и расширение падает с
  `Extension is invalid`. Поэтому в `androidResources` задан явный
  `ignoreAssetsPattern` без `<dir>_*`.

## Установка

```powershell
adb install -r GreckaTube-1.6.apk
adb shell am start -n com.greckatube.app/.MainActivity
```

На Huawei при установке через ADB появляется экран AppGallery с предупреждением —
нужно нажать «УСТАНОВИТЬ» (иногда перед этим системное «ПРОДОЛЖИТЬ»).

## Проверка (выполнена на Huawei P40 Lite, Android 10)

- `adb logcat -s GreckaTube:V` →
  `uBlock Origin ready: uBlock0@raymondhill.net v1.78.2`,
  `Video Background Play Fix ready: video-bg-play@timdream.org v1.8.1`.
- uBlock: панель `dashboard.html` показывает 165 331 сетевых + 78 308 косметических правил;
  запросы к `adnxs.com` и `amazon-adsystem.com` блокируются, контрольный `example.com` открывается.
- YouTube: ролик стартует без рекламы; кнопка полного экрана → ландшафт 2310×1080 без панелей.
- **Фон (Home):** `PlaybackService isForeground=true`, wake lock `GreckaTube:playback` удерживается,
  OpenSL ES плеер остаётся в `state:started`; после возврата позиция видео ушла вперёд.
- **Выключенный экран:** `mWakefulness=Asleep`, сервис и wake lock живы, плеер `state:started`;
  после разблокировки видео на позиции ~2:42 (играло без остановки).

## Обновление расширений

- **uBlock Origin:** скачать `https://addons.mozilla.org/firefox/downloads/latest/ublock-origin/latest.xpi`,
  распаковать в `app/src/main/assets/extensions/ublock_origin/` (manifest.json в корне), пересобрать.
  id в `manifest.json` должен совпадать с `UBO_ID` в `MainActivity.java` (`uBlock0@raymondhill.net`).
- **Video Background Play Fix:** `https://addons.mozilla.org/firefox/downloads/latest/video-background-play-fix/latest.xpi`
  (или github.com/mozilla/video-bg-play), распаковать в `app/src/main/assets/extensions/video_bg_play/`.
  id — `video-bg-play@timdream.org` (`VBG_ID`).

## Обновление GeckoView

Поменять версию в `app/build.gradle.kts` и положить новые `*.aar/.pom/.module` в
`m2/org/mozilla/geckoview/geckoview/<версия>/`.

## Совместимость с Android 15/16 (Samsung Galaxy S26 FE и др.)

- `minSdk 26`, только `arm64-v8a` — подходит для S26 FE (Android 16, arm64).
- На Android 15+ система принудительно включает edge-to-edge для targetSdk 35+. В 1.3 добавлена
  обработка `WindowInsets`: в обычном режиме к корню применяются отступы под системные панели и
  вырез (`systemBars() | displayCutout()`), в полноэкранном видео отступы нулевые. На Android 10
  (P40 Lite) отступы приходят нулевыми (их учитывает окно), поэтому двойного отступа нет.
- Samsung One UI: при установке APK вне Play может мешать «Автоблокировка» (Auto Blocker) —
  отключить в Настройки → Безопасность и конфиденциальность; Play Protect спросит
  подтверждение — «Установить всё равно». На Android 13+ разрешить уведомления (для плашки
  foreground-сервиса). Если система агрессивно душит фон — Настройки → Батарея → Ограничения
  в фоне → для GreckaTube выбрать «Без ограничений» / убрать из «Спящих приложений».
- На реальном S26 FE не проверялось (доступа к устройству не было).

## Автопереход к следующему треку в плейлисте

- В Firefox для Android с Video Background Play Fix следующий трек в фоне часто не запускается —
  это известная проблема расширения (issues mozilla/video-bg-play #65, #32, #61): аддон прячет
  только Page Visibility API, но не может повлиять на то, что после остановки звука Firefox/Android
  считают вкладку фоновой и душат её JS. Текущий трек доигрывает, а запуск следующего — нет.
- В GreckaTube сессия всегда активна (`setActive(true)`, без `setActive(false)` в `onPause`) и
  удерживается foreground-сервис с wake lock, поэтому JS страницы продолжает работать в фоне.
- Проверка на Mix-плейлисте (первый ролик 19 с): очередь есть (кнопка Next переключает на
  следующее видео), но после естественного конца ролика YouTube сам не переключился даже на
  переднем плане. Значит, автопереход зависит от логики/настроек YouTube (автовоспроизведение).
  Для гарантированного перехода можно добавить свой watchdog-скрипт (по мотивам PR #62 / форка
  «Plays On»): ловить `ended` у `<video>` и программно нажимать «следующее».

## Публикация на GitHub

Репозиторий: `https://github.com/sasasnam122/GreckaTube` (аккаунт `sasasnam122`).


В репозиторий попадает только исходный код и ресурсы (`.gitignore` исключает `build/`, `m2/`,
`*.apk`, `local.properties`, `app/greckatube.keystore`). GeckoView при сборке скачивается
с `https://maven.mozilla.org/maven2/` (репозиторий указан в `settings.gradle.kts`).

- Сборка в CI: `.github/workflows/build.yml` (JDK 21 + Android SDK 37.2 + `./gradlew assembleRelease`).
- Чтобы CI подписывал APK тем же ключом, что и релиз на телефоне, добавьте секрет
  `KEYSTORE_BASE64` = base64 от `app/greckatube.keystore`
  (`[Convert]::ToBase64String([IO.File]::ReadAllBytes("app\greckatube.keystore"))`).
  Без секрета APK соберётся с debug-подписью (обновить им release-установку нельзя).
- Готовый APK прикладывается к GitHub Releases (не коммитится в git — файл 98 МБ).
- Лицензия проекта — GPL-3.0 (в APK встроен uBlock Origin под GPLv3; GeckoView — MPL-2.0,
  Video Background Play Fix — MIT).

## Планшеты

- Определение: `smallestScreenWidthDp >= 600` (планшеты; большие складные в развёрнутом виде).
- На планшете открывается десктопная версия YouTube: `https://www.youtube.com/` с
  `USER_AGENT_MODE_DESKTOP` + `VIEWPORT_MODE_DESKTOP` (сетка видео, боковое меню, полная вёрстка).
- На телефоне — `https://m.youtube.com/` с мобильными UA/viewport.
- Ссылки нормализуются (`m.youtube.com` ↔ `www.youtube.com`), а при смене класса окна
  (`onConfigurationChanged`: складной телефон, мультиокно, смена плотности) сессия пересоздаётся
  с новым режимом, текущий адрес сохраняется.
- Полноэкранное видео, uBlock Origin, Video Background Play Fix и фоновое воспроизведение
  работают в обоих режимах одинаково.

## Ограничения и заметки

- Одна вкладка, нет адресной строки и меню — по замыслу.
- Только `arm64-v8a`.
- В фоне звук идёт, но на некоторых прошивках (EMUI) агрессивная экономия батареи может
  выгружать приложение — тогда стоит разрешить GreckaTube «Работа в фоне» в настройках батареи.
- На Android 13+ для показа уведомления сервиса при первом запуске запрашивается разрешение
  на уведомления (на Android 10 не требуется).
- uBlock Origin сам обновляет списки фильтров по сети; YouTube периодически воюет с блокировщиками.
