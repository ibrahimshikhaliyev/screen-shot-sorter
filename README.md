# ScreenSort

Android app that files each new screenshot into a Gallery album named after the app it was
taken in.

Take a screenshot in WhatsApp → it moves to `Pictures/Screenshots/WhatsApp-screenshots/` → a
**WhatsApp-screenshots** album appears in the Gallery. The album name format can be changed in
Settings.

With **Ask which album** (on by default, needs *Display over other apps*), a small sheet slides
down over the app you're in after each screenshot, with your albums and **+ New album**, like
saving a post to a collection. Tap one, or ignore it and it goes to the app's album as usual.

- Kotlin, Jetpack Compose (Material 3), MVVM, coroutines, Room, DataStore
- minSdk 30 (Android 11), targetSdk 35
- For personal sideloading only: it uses **All files access**, which Google Play doesn't allow for this kind of app.

---

## How it works

1. **Watch.** A foreground service (with a small silent notification) registers a
   `ContentObserver` on `MediaStore.Images.Media.EXTERNAL_CONTENT_URI`. A burst of changes is
   debounced (0.3 s of quiet, at most ~2 s). A file counts as a screenshot if `RELATIVE_PATH` or `DISPLAY_NAME`
   contains "screenshot" (any case). Files still being written (`IS_PENDING = 1`) are skipped
   and checked again a moment later.
2. **Find the app**, in this order:
   1. **File name.** Many phones add the app to the name:
      | Phone | Example | Read as |
      |---|---|---|
      | Samsung | `Screenshot_20261127_143000_WhatsApp.jpg` | app name |
      | Xiaomi, Huawei | `Screenshot_2026-11-27-14-30-00-123_com.whatsapp.jpg` | package → app name |
      | OPPO, OnePlus, realme | `Screenshot_…_6012fa4d…65e7.jpg` | MD5 of the package → app name (best effort) |
      | Pixel, Motorola, stock | `Screenshot_20261127-143000.png` | nothing, so go to step 2 |
   2. **Usage access.** Picks the app with the latest `ACTIVITY_RESUMED` event before the
      screenshot was added. System UI, screenshot tools, the share sheet, permission dialogs
      and ScreenSort itself are ignored. If the latest app is the home screen, the screenshot
      goes to **Other**.
   3. **Name.** Package names become readable names via `PackageManager.getApplicationLabel`,
      cleaned up to be safe as folder names.
   4. **Fallback.** If nothing is found, the screenshot goes to **Other**.
3. **Move.** Updates the MediaStore `RELATIVE_PATH` to `<base>/<App>-screenshots/`. This keeps the same
   media ID, so an open screenshot preview or share still works. If the update fails, the file
   is copied to the new folder and the original is deleted.
4. **Remember.** Every processed file is stored in a small Room table by media ID, so a moved
   file (which triggers the observer again) isn't processed twice.

### Ask which album

**Ask which album** is on by default and can be switched off on the main screen or in
Settings. It needs *Display over other apps*; without it, screenshots are sorted by app as
above. While it's on and allowed, step 3 waits for you:

- Steps 1–2 run as usual, then a sheet appears at the top of the screen, over the app you're
  in. It shows the screenshot, **New album**, the app's album marked **Suggested**, and every
  other album below the base folder (newest first, each with its latest screenshot as cover).
- **Tap an album** to move it there. **New album** asks for a name and creates
  `<base>/<name>/`; typing the name of an existing album uses that album.
- **Tap outside, tap ×, or wait 10 s** and it goes to the suggested app album, exactly as
  without this setting. Touching the sheet stops the 10 s countdown.
- Excluded apps aren't asked about. Screenshots more than 2 minutes old when first seen (e.g.
  caught up on after the service was killed) are sorted by app without asking.
- Albums are just the folders below the base folder, read from MediaStore, so the list matches
  the Gallery. An album whose screenshots you all deleted disappears.
- A screenshot you put in an album you named keeps that album when you change the album-name
  pattern; only a base-folder change moves it (with **Move to the new folders**).

The sheet sits at the top because the system's own screenshot preview (thumbnail, Share, Edit)
covers the bottom of the screen for the first few seconds on most phones.

Every decision is logged under the tag `ScreenSort`:

```
I ScreenSort: #25 "Screenshot_20261127-150427.png" in Pictures/Screenshots/: USAGE_STATS → Settings (no app in file name; com.android.settings was resumed 5s before the screenshot)
I ScreenSort: #25 "Screenshot_20261127-150427.png" in Pictures/Screenshots/: moved to Pictures/Screenshots/Settings/
```

---

## Build

Requirements: JDK 17+ (21 works) and the Android SDK with **platform 37.2** and build-tools 36+.
The latest AndroidX libraries need compileSdk 37.1+. That only affects compiling; the app
still runs on Android 11 and up.

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools   # or put sdk.dir in local.properties
sdkmanager "platforms;android-37.2"                                 # once

./gradlew testDebugUnitTest   # unit tests for the detection logic (72 tests)
./gradlew assembleDebug       # → app/build/outputs/apk/debug/app-debug.apk
```

## Install

With USB debugging on:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Or copy the APK to the phone (Telegram, cable, cloud) and open it there; Android asks to
allow installing from that app. Updates must be signed with the same debug key
(`~/.android/debug.keystore`), so build them on the same computer. After an update the
service restarts by itself.

## Grant the permissions

Open ScreenSort. The setup screen lists four items, each with a **Grant** button that opens
the right system page. A green check appears once an item is granted, and the **Start
sorting** switch appears once all four are.

| Item | Why | Where it's turned on |
|---|---|---|
| All files access | Move screenshots that the system's screenshot tool owns | Special app access → All files access |
| Usage access | Find the app when the file name doesn't say | Special app access → Usage access |
| Notifications | Android requires a notification for a background service | System dialog (Android 13+) or app notification settings |
| Unrestricted battery | Keep the service from being killed | "Let app always run in background?" dialog |

**Ask which album** needs one more, *Display over other apps*. It's listed as optional on the
setup screen; until it's granted, the main screen and Settings show an **Allow** button and
screenshots are sorted by app.

The same can be done over adb, which is handy for testing:

```bash
adb shell appops set --uid app.screensort MANAGE_EXTERNAL_STORAGE allow
adb shell appops set app.screensort GET_USAGE_STATS allow
adb shell pm grant app.screensort android.permission.POST_NOTIFICATIONS
adb shell dumpsys deviceidle whitelist +app.screensort
adb shell appops set app.screensort SYSTEM_ALERT_WINDOW allow   # only for Ask which album
```

**Samsung (One UI):** also go to *Settings → Battery → Background usage limits → Never sleeping
apps* and add ScreenSort. In *Apps → ScreenSort → Battery*, choose *Unrestricted*.
**Xiaomi (MIUI/HyperOS):** turn on *Autostart*, set *Battery saver → No restrictions*, and
lock the app in Recents (pull its card down). See https://dontkillmyapp.com for other brands.

## Use

- **Main screen:** the on/off switch, the **Ask which album** switch, the 50 most recently
  sorted screenshots (tap one to open it), and **Sort existing screenshots**.
- **Sort existing screenshots** looks at screenshots that aren't in an app folder yet. It uses
  the file name only, because usage history isn't reliable for old files. It shows a summary
  first: how many have an app in the name, how many would go to *Other*, and how many are
  excluded. Then choose **Sort all** or **Known only**.
- **Settings**
  - **Ask which album:** the same switch as on the main screen (see above).
  - **Base folder:** default `Pictures/Screenshots`. It must start with `Pictures/` or
    `DCIM/`, because Android only allows images there.
  - **Album name:** default `[app]-screenshots`, where `[app]` is replaced by the app name.
    Use `[app]` alone for plain `WhatsApp`, or something like `Screens - [app]`.
  - **Move to the new folders:** after you change the base folder or album name, a card shows
    how many already-sorted screenshots are in the old folders, with a button to move them.
    Screenshots you've moved yourself since are left alone.
  - **Rename apps:** e.g. `com.instagram.android → Insta` gives the album `Insta-screenshots`.
    The key can be a package name, a detected name (`Instagram`), or `Other`.
  - **Excluded apps:** screenshots from these stay where they are. Pick an installed app, or
    type a name. Add `Other` to leave unrecognized screenshots alone.

## Test

1. Turn sorting on.
2. Take screenshots in a few apps: WhatsApp, Chrome, Instagram, Settings, and the home screen.
3. Within about 3 seconds each one disappears from *Screenshots* and shows up in an album
   named after the app, e.g. *WhatsApp-screenshots* (the home-screen one in
   *Other-screenshots*). It also appears in ScreenSort's
   *Recently sorted* list, and the notification says "Last: WhatsApp at 14:30".
4. Watch the decisions live:
   ```bash
   adb logcat -s ScreenSort
   ```
5. Check where files ended up:
   ```bash
   adb shell content query --uri content://media/external/images/media \
     --projection _id:_display_name:relative_path:bucket_display_name
   ```

**Faking other phones' file names on an emulator.** The system screenshot tool creates the
file as *pending* and then publishes it. You can do the same from adb:

```bash
adb push some.jpg "/sdcard/DCIM/Screenshots/Screenshot_20261127_143000_WhatsApp.jpg"
id=$(adb shell content query --uri content://media/external/images/media --projection _id \
      --where "\"_display_name='Screenshot_20261127_143000_WhatsApp.jpg'\"" | grep -oE '[0-9]+$')
adb shell content update --uri content://media/external/images/media/$id --bind is_pending:i:0
```

A plain `adb push` without the last step leaves the file pending and owned by the shell, so
ScreenSort ignores it (correctly).

---

## Project layout

```
app/src/main/java/app/screensort/
├── detection/          Pure Kotlin, no Android imports; unit-tested
│   ├── ScreenshotFilenameParser.kt   file name → app label / package / package hash
│   ├── ForegroundAppResolver.kt      usage events → foreground app at screenshot time
│   ├── SourceAppResolver.kt          the detection pipeline (file name → usage → label)
│   ├── SortDecider.kt                detection + renames/exclusions → move or leave
│   └── FolderNames.kt                folder-name cleanup, base folder rules, path checks
├── platform/           Android adapters: MediaStore, PackageManager, UsageStats, permissions
├── data/               DataStore settings, Room table of processed screenshots
├── sorting/            ScreenshotSorter (the engine), "Sort existing" controller
├── service/            Foreground service + ContentObserver, boot receiver
├── prompt/             "Ask which album": overlay window, album sheet (Compose), controller, album cache
├── ui/                 Compose screens (setup, main, settings) and view models
└── AppContainer.kt     Hand-written dependency container (no Hilt needed at this size)
```

Every permission is explained in `AndroidManifest.xml`.

---

## Known limitations

- **Ask which album is hidden behind system dialogs.** Android hides other apps' overlays while
  a permission dialog (or similar system window) is on screen. If you take a screenshot then,
  the sheet stays hidden and the screenshot goes to the app's album after 10 s.
- **Battery killers.** Samsung, Xiaomi, OPPO/OnePlus/realme, Huawei and Vivo may still stop
  the service despite the battery exemption. If screenshots stop being sorted, open the app;
  that restarts the service, and it catches up on screenshots from the last 24 hours. See the
  Samsung/Xiaomi steps above.
- **Phones without the app in the file name** (Pixel, Motorola, Nokia, stock Android) depend
  on usage history, which only knows which *activity* was in front:
  - A screenshot of the notification shade, lock screen, a floating/bubble window or
    picture-in-picture is credited to the app underneath.
  - In split screen, the app last touched wins.
  - A system dialog shown over an app is credited to that app.
  - Without Usage access, these screenshots go to *Other*.
- **"Sort existing" only uses file names.** On those phones every old screenshot has no app
  name. Use **Known only** to leave them alone, or **Sort all** to put them in *Other*.
- **OPPO/OnePlus/realme hashes** are believed to be the MD5 of the package name. This is
  implemented, but not verified on a real device. Only apps with a launcher icon can be
  matched; others fall back to usage history.
- **Samsung writes the app name in the phone's language** at the moment of capture. If you
  change the system language later, the same app can end up in two albums (e.g. "Settings"
  and "Настройки"). Merge them with a rename.
- **Screenshots taken while sorting is off** are not sorted when you turn it back on. Use
  *Sort existing* for those.
- **Name clashes:** if the target folder already has a file with that name, Android adds
  " (1)". Nothing is overwritten.
- **The copy fallback** (used only if the MediaStore move fails) gives the file a new media
  ID, so a screenshot preview that is still open may lose its file.
- **Other users and profiles:** screenshots in a Work profile or Samsung Secure Folder belong
  to another user and aren't seen.
- **Not backed up.** App data is excluded from cloud backup and phone-to-phone transfer,
  because media IDs differ between phones. Set your renames/exclusions again on a new phone.
- **Play Store:** this can't be published there as-is. All files access is reserved for file
  managers, backup tools and similar apps.
