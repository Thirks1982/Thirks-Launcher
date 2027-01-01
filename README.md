# ThirksLauncher

An original, advert-free launcher for Fire TV Cube Gen 3 (AFTGAZL), targeting Fire OS 7 / Android 9. The offline Dark Glass interface provides a remote-controlled dock, app drawer, folders, hidden apps, a local wallpaper and clock. Hold OK on a tile to organize it. The Settings menu exposes Fire TV Settings and compatible passthrough inputs when an activity can open them.

## Build

Use Gradle 8.7, a JDK 17 or newer and Android SDK 34. Set `ANDROID_HOME` to the SDK, then run `gradle :app:assembleDebug`. The APK is `app/build/outputs/apk/debug/app-debug.apk`.

## Try it on the Cube

1. Install the APK with your usual sideloading tool and open ThirksLauncher from Fire TV's apps. Verify D-pad navigation, app launches and the Amazon Home escape before enabling redirection.
2. To evaluate the launcher with your current Home on Fire setup, select ThirksLauncher as its target. To test the integrated redirect, first pause Home on Fire so the two services do not compete.
3. Enable **ThirksLauncher Home redirection** in Android accessibility settings, then choose **Enable physical Home redirection** in the launcher. If Fire OS hides the service, use the one-time shell setup below. Physical Home can still incur the platform's app-switch delay. The service does not need window-content access, system-log access or a standing ADB connection.
4. To use a spare key, choose **Set a remote shortcut**, then press a supported number, colour or media button. The key must reach Android's accessibility input path. Fire OS can reserve some keys.

The compact dock shows ThirksIPTV first when visible, then previously pinned apps in saved order and other visible apps alphabetically. Use **Settings → Hidden apps → Unhide app** to add an app. Hold OK on an icon to move or hide it. The focused app name appears below the icons.

**Home Controls → Home redirection status** shows whether Fire OS connected the service and whether physical redirection is on. If the service is connected but Home still opens Amazon, Fire OS may be using a window event this build does not recognize.

With **double-press escape** enabled, press Home twice about half a second apart to stay in Amazon Home. The second press must arrive after ThirksLauncher appears. During a slow Fire OS handoff, use the hold gesture or the Amazon Home button instead. **Hold escape** is opt-in and applies while ThirksLauncher is visible. The Settings key may trigger the same quick panel on some remotes. Both gestures temporarily suspend redirects until you leave Amazon Home for another activity, use your configured shortcut, or turn redirection off and back on.

**Amazon Home** pauses physical Home redirection before requesting stock Home. Press the remote's Home if Amazon's activity cannot be launched directly. From Fire TV Settings, you can disable the service or uninstall the app. You can re-enable your previous Home on Fire configuration afterward.

### One-time shell setup for Fire OS

Run in the Cube's ADB shell if the accessibility menu hides the service. First pause Home on Fire through its own UI. The command appends only ThirksLauncher's component and preserves the other entries.

```sh
service=dev.thirks.launcher/.HomeService
enabled=$(settings get secure enabled_accessibility_services)
case ":$enabled:" in
  *":$service:"*|*":dev.thirks.launcher/dev.thirks.launcher.HomeService:"*) ;;
  :null:|::) settings put secure enabled_accessibility_services "$service" ;;
  *) settings put secure enabled_accessibility_services "$enabled:$service" ;;
esac
settings put secure accessibility_enabled 1
```

Then enable physical Home redirection in the launcher. You can turn ADB debugging back off after setup.

To remove just ThirksLauncher's component before uninstalling, run:

```sh
enabled=$(settings get secure enabled_accessibility_services)
remaining=$(printf '%s' "$enabled" | tr ':' '\n' |
  grep -vxE 'dev\.thirks\.launcher/(\.HomeService|dev\.thirks\.launcher\.HomeService)' |
  paste -sd ':' -)
if [ -n "$remaining" ] && [ "$remaining" != null ]; then
  settings put secure enabled_accessibility_services "$remaining"
else
  settings delete secure enabled_accessibility_services
fi
```

## Discovery shelf

ThirksIPTV 0.24.48 supplies cached artwork. The additional Hub shortcuts and Featured feed require the 0.24.49 companion update. Enable **Settings → Streaming Service Hubs → Share cached Hub tiles with ThirksLauncher** and browse each service you want included. The launcher combines those services, alternating sources and removing duplicate titles. Switch between **New releases**, **Trending** (cached charts) and **Popular**. Focus a poster to preview the title or select it to open details. On a phone, swipe the rail to update the preview.

Select a service logo to filter both rows and the carousel. Select **All** or press Back to clear the filter. Hold OK or long-press a logo to open that service’s Streaming Hub in ThirksIPTV directly. Only services with current shared titles appear. The launcher uses the installed ThirksIPTV logo resources with a text fallback. With the optional 0.24.49 companion, pressing the selected service again opens its Hub. Use **Settings → Pause carousel** to stop automatic rotation. The Featured carousel combines visible Hub picks and rotates every five seconds while idle. Browsing a poster or focusing the banner pauses rotation. Select the banner to open details. With older caches the carousel uses the selected category until you revisit a Hub. Scroll down for a second category when it has additional titles.

The provider grants read access to the launcher on one local URI. Each visited Hub keeps up to 12 titles per category for seven days. Only the shared titles can request thumbnails or backdrops. Featured artwork stays beside the preview text and uses the cached poster when a landscape image is unavailable. A local wallpaper can fill the screen when it has enough pixels for the crop. Smaller photos fit within the screen. The launcher keeps a bounded in-memory image cache and makes no Internet requests. Turn sharing off in ThirksIPTV to revoke access or hide Discovery in launcher settings.

## Device status

The owner's Cube reports firmware `PS7719.5896N`, Home on Fire 1.5.2, and 3840×2160 output at 59.94 Hz with a 1920×1080 logical override. ThirksLauncher's redirection and HDMI routing still need on-device validation. The Home handoff uses bounded retries and an optional accessibility cover. The cover can reduce the Amazon Home flash after Fire OS delivers the Home window event. You can turn it on in Home Controls. ThirksLauncher remains independent of ThirksIPTV.

- [Research](RESEARCH.md)
- [Roadmap](ROADMAP.md)
- [Baseline protocol](BASELINE.md)

### Continue Watching and Sports Today

Use launcher 0.1.9 with ThirksIPTV 0.24.49. Under **Settings → Streaming Service Hubs** in ThirksIPTV, enable **Share cached Hub tiles with ThirksLauncher**. Visit Sports Centre to populate the fixture cache. For progress, also enable **Share Continue Watching with ThirksLauncher** and keep Continue Watching visible in ThirksIPTV. Anyone using the launcher can see shared titles.

- Continue Watching shows up to ten unfinished titles with saved progress and a known duration. Select one to resume at the latest saved position.
- Sports Today shows up to sixteen fixtures starting on the device’s local date. LIVE reflects the cached time window and may lag delays or early finishes. Select a fixture for Sports Centre. No scores are requested by the launcher.
- Both rows work without Hub posters. Empty rows disappear. The launcher checks for changes on return and each minute while the dock is visible.

The existing cards URI accepts selection `extras_v1`. Each row contains kind (resume or sport), opaque token, label, subtitle, position, duration, start and end. Times are milliseconds, with epoch times for fixtures. The explicit discovery intent returns only extra_kind and extra_token. ThirksIPTV checks current permissions and resolves the record locally. No playback URLs cross this interface.

### Continue Watching artwork

Launcher 0.1.11 and ThirksIPTV 0.24.50 reuse the existing Continue Watching grant. The launcher requests a thumbnail via `artwork_v1` with arguments `resume`, the shared token and `backdrop`. ThirksIPTV checks that the title is still shared before reading its local image cache. The launcher receives a JPEG and never needs the source URL. The optional subtitle field carries the episode number.

Visit ThirksIPTV Home and scroll to Continue Watching to populate missing images. After a cold start the catalogue may be unavailable until ThirksIPTV opens. When the backdrop is missing, the launcher can show cached cover art or a text tile. Resume works independently of the image.

### Detailed fixtures and My Watchlist

Launcher 0.1.13 and ThirksIPTV 0.24.52 add venue and cached UK broadcaster names to Sports Today when available. Select a fixture to open its details in Sports Centre.

To show saved films and TV shows, enable **Share My Watchlist with ThirksLauncher** under **Settings → Streaming Service Hubs** in ThirksIPTV. The launcher shows up to 20 saved titles, newest first, with artwork from the local cache when available. Select a card to open its title details. Turning off watchlist sharing removes the row.

The launcher reads the versioned `extras_v2` cursor and falls back to `extras_v1` with older ThirksIPTV versions. V2 adds a `detail` column and the `watchlist` kind. Watchlist tiles use `artwork_v1` with arguments `watchlist`, the shared token and `poster`. The same URI grant controls both versions.

## GitHub releases and updates

Download `ThirksLauncher-<version>.apk` from the project's [GitHub Releases](https://github.com/Thirks1982/Thirks-Launcher/releases/latest) for the first install. Subsequent builds signed with the same key install over the current app and keep its settings.

The launcher checks the latest stable release at most once per day while it is open. Under **Settings → Software update**, you can check immediately or turn automatic checks off. When a newer release is available, choose **Download** and confirm the Android installer. Android may first ask you to allow installs from ThirksLauncher. The app verifies the downloaded package name, version and signing certificate before opening the installer.

To publish a signed release, configure these GitHub Actions repository secrets in **Settings → Secrets and variables → Actions**.

- `LAUNCHER_KEYSTORE_BASE64` contains the base64-encoded release keystore.
- `LAUNCHER_STORE_PASSWORD` contains its store password.
- `LAUNCHER_KEY_ALIAS` selects the launcher signing key.
- `LAUNCHER_KEY_PASSWORD` contains the signing key password.

Use the same signing key for every release. To update a previously installed APK in place, use the key from that APK's original build. Keep the keystore and credentials outside Git. Increment both version fields in `app/build.gradle`, then push a tag such as `v0.1.14` matching the version name. The workflow runs the release unit tests, builds the APK and publishes it to GitHub Releases.
