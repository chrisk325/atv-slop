# ATV Launcher

A Home Screen for Android TV that looks, moves and behaves like tvOS 26: a glass dock over full-screen
artwork, Continue Watching right where you focus an app, springy icons, folders, Control Center and an app
switcher. It is built to stay smooth on small 32-bit TVs with little memory.

![Home Screen with the dock and Continue Watching](docs/images/home.jpg)

| | |
| --- | --- |
| ![Continue Watching](docs/images/continue-watching.jpg) | ![Full-screen Top Shelf](docs/images/full-screen.jpg) |
| ![App grid](docs/images/grid.jpg) | ![Hold OK for the menu](docs/images/menu.jpg) |
| ![Rearranging icons](docs/images/edit.jpg) | ![Folder](docs/images/folder.jpg) |
| ![Control Center](docs/images/control-center.jpg) | ![App switcher](docs/images/app-switcher.jpg) |
| ![Settings](docs/images/settings.jpg) | |

## Install

1. Get the APK:
   - **Releases** page of this repository, or
   - **Actions** › newest *Release APK* run › **Artifacts** (you need to be signed in to GitHub).
2. Choose the right file. Most TVs, even new ones, run a 32-bit Android.

   | File | For |
   | --- | --- |
   | `…-armeabi-v7a.apk` | **32-bit TVs and boxes. Start with this one.** |
   | `…-arm64-v8a.apk` | 64-bit devices |
   | `…-universal.apk` | Any device, if you are not sure |

3. Put it on the TV, either with a sideloading app such as *Send files to TV* or *Downloader*, or over adb:

   ```sh
   adb connect <TV address>
   adb install -r atv-launcher-<version>-armeabi-v7a.apk
   ```

4. Open **ATV Launcher** and follow the welcome screens.

Needs Android 8.0 or newer.

## Make it the default launcher

Choose ATV Launcher in the welcome screens or in **Settings › Default Launcher**. On some TVs that is all.

On many it is not: Android lets a TV's own launcher outrank every app you install, so Home keeps opening the old one
even though ATV Launcher is selected. There are two ways around that.

**1. The Home button service (no computer needed).** Turn on **ATV Launcher Home button** in the TV's *Settings ›
Accessibility*. Home then opens ATV Launcher, pressing it twice opens the app switcher, and holding it opens Control
Center above any app. The service handles only the Home button and does not read what is on the screen. If the TV blocks the
switch because the app was sideloaded (Android 13 and newer), allow it over adb first:

```sh
adb shell appops set dev.atv.launcher ACCESS_RESTRICTED_SETTINGS allow
```

**2. Switch the old launcher off over adb.** Do this only after ATV Launcher is installed and opens properly.

```sh
adb shell cmd package set-home-activity dev.atv.launcher/.HomeActivity
adb shell pm disable-user --user 0 com.google.android.tvlauncher        # Android TV
adb shell pm disable-user --user 0 com.google.android.apps.tv.launcherx # Google TV
```

Use the line that matches your TV. Other brands use other names; this prints yours:

```sh
adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
```

**Going back.** If you switched the old launcher off, switch it on again *before* you uninstall ATV Launcher, or the TV is
left without a Home Screen:

```sh
adb shell pm enable com.google.android.tvlauncher
adb shell cmd package set-home-activity com.google.android.tvlauncher/.MainActivity
```

## Continue Watching

Focus an app in the dock and the top of the screen fills with what that app offers: things to resume first, with
progress and time left, then its other rows. OK on a card continues playback in the app.

This comes from Android TV's own content provider. Apps publish *Watch Next* entries and channels there, and the
launcher reads them, so there is nothing to sign in to.

- **Nuvio** publishes its Continue Watching list by itself. If nothing shows up, open a recent version of Nuvio once and
  play something.
- YouTube, streaming apps, Plex, Jellyfin and others appear when their TV version publishes rows. What they publish,
  and when, is up to each app and can depend on your region and account.
- **Apps that publish nothing** show their own artwork instead. The launcher cannot look inside them.

The launcher needs the *TV listings* permission and asks for it at first start. If your TV shows no dialog:

```sh
adb shell pm grant dev.atv.launcher android.permission.READ_TV_LISTINGS
```

You can turn the Top Shelf off for a single app, or remove one entry: hold OK on it.

## Remote control

| Press | Does |
| --- | --- |
| **OK** | Open the app, resume the card |
| **Hold OK** | Menu for the app: Edit Home Screen, Move to (dock, folders), Top Shelf, Hide, App Info, Delete |
| **Up** from the dock | Into the Continue Watching cards; Up again for the full-screen Top Shelf, then the clock |
| **Play/Pause** | Resume what the dock app shows; while editing, the menu for the icon |
| **Back** | One step out, then to the first dock app, then the screen saver |
| **Hold Back**, or **Menu** | Control Center |
| **Home** | Back to the top of the Home Screen |
| **Home twice** | App switcher |
| **Hold Home** | Control Center above any app (needs the Home button service) |

**Rearranging:** hold OK on an icon and choose *Edit Home Screen*. The icons jiggle and yours is picked up. Move it with the
arrows, also between dock and grid, press OK to put it down, and Back when you are done.

## Smoothness and glass

Glass is drawn with Kyant's [Backdrop](https://github.com/Kyant0/AndroidLiquidGlass). **Settings** offers four levels:

| Glass | What it draws | Needs |
| --- | --- | --- |
| Liquid | Blur, refraction at the edges, highlights | Android 13 |
| Frosted | Blur | Android 12 |
| Performance | Artwork blurred once in advance, no live effects | Any |
| **Automatic** | The best of these that your TV keeps up with | |

Automatic measures real frame times and steps down for good when the GPU falls behind. On a TV that still feels
heavy, choose Performance, turn on Reduce Motion, or both.

Android compiles a sideloaded app in the background while the TV is idle. To do it right away, open the launcher once and
run:

```sh
adb shell cmd package compile -m speed-profile -f dev.atv.launcher
```

## Build it yourself

JDK 21 and the Android SDK (platform 37.2, build-tools 37.0.0):

```sh
./gradlew :app:assembleRelease     # app/build/outputs/apk/release/
./gradlew :app:testDebugUnitTest
```

[`release.yml`](.github/workflows/release.yml) does the same for every push. A tag such as `v1.2.0` also creates a GitHub
Release with the three APKs, and *Run workflow* builds any version name you type in.

### Signing

Without further setup, builds are signed with `signing/sideload.keystore`. **That key is public**: it is in this
repository together with its password. It is there so that a new build installs over the old one, and it proves
nothing about who built an APK. Install only builds from a source you trust, and use your own key if you hand them to
others:

```sh
keytool -genkeypair -keystore release.keystore -alias atv -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 release.keystore
```

Then add these under **Settings › Secrets and variables › Actions**:

| Secret | Value |
| --- | --- |
| `KEYSTORE_BASE64` | Output of the `base64` command |
| `KEYSTORE_PASSWORD` | Keystore password |
| `KEY_ALIAS` | `atv` in the example |
| `KEY_PASSWORD` | Key password, if it differs from the keystore password |

Keep the keystore somewhere safe. Android refuses an update signed with a different key, so after switching you have to
uninstall the old build once, which also resets your layout. Pull requests from forks never see the secrets.

## Credits

- [Backdrop](https://github.com/Kyant0/AndroidLiquidGlass) by Kyant, Apache 2.0
- [Inter](https://rsms.me/inter/) by The Inter Project Authors, SIL Open Font License 1.1
- [Lucide](https://lucide.dev) icons, ISC and MIT
- Film stills in the screenshots: © Blender Foundation, [studio.blender.org](https://studio.blender.org), CC BY

Details and licence texts are in [THIRD_PARTY.md](THIRD_PARTY.md).

This is an independent hobby project. It is not affiliated with, endorsed by or sponsored by Apple, Google or any of the
apps shown, and contains none of their code or artwork. Apple TV and tvOS are trademarks of Apple Inc.; other names
belong to their owners.
