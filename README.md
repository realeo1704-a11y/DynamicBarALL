<p align="center">
  <img src="assets/dynamic-bar.png" alt="Dynamic Bar" width="600">
</p>

# Dynamic Bar

An Android app (version 12 or later) that replicates the "dynamic bar" feature from four different systems: ColorOS 17 (OPPO), One UI 9.5 (Samsung), OriginOS 7 (vivo), and HarmonyOS (Huawei). It includes a capsule around the camera, transitions between activities, cards, and an "island" view on the lock screen. Position and behavior can be customized for each style, while the content displayed remains consistent across all of them. Built with Kotlin; no external libraries used.

Watch the video I made about it: [DynamicBar: I and Claude Put 4 Dynamic Bars in One Android App](https://youtu.be/FGScr_nTiKQ).

    ./gradlew assembleRelease # app/build/outputs/apk/release/app-release.apk
    ./gradlew testDebugUnitTest

| File | Function |
| --- | --- |
| `BarView.kt`, `BarContent.kt` | ColorOS 17, and the foundation for other styles: motion patterns derived from video, gestures, and content |
| `OneBarView.kt`, `OneContent.kt` | One UI 9.5: capsules that push against each other, stacked cards |
| `OriginBarView.kt`, `OriginContent.kt` | OriginOS 7: a "drop" shape next to the capsule, a card surrounding the camera |
| `HarmonyBarView.kt`, `HarmonyContent.kt` | HarmonyOS: a "drop" shape to the right of the camera, with cards "dripping" out from it |
| `MainActivity.kt`, `Page.kt`, `Ui.kt` | Interface built with Material 3 Expressive: features three tabs, grouped rows, switches, and sliders |
| `Style.kt`, `StyleActivity.kt` | A list of available styles and a screen for selecting them |
| `BarService.kt`, `Frost.kt` | Manages an overlay window on top of the screen and applies a background blur |
| `NotificationReader.kt` | Detects timers, downloads, calls, and other events from system notifications |
| `NotificationSource.kt` | listens for notifications and music player status |
| `QuickPanel.kt` | panel that opens when tapping the empty center area |
| `ReplyActivity.kt`, `FavoritesActivity.kt`, `AppsActivity.kt`, `BarTile.kt` | message replies, panel apps, app selection, quick-settings tile |
| `SystemSource.kt` | battery, headphones, Wi-Fi, ringtone, flashlight |
| `Live.kt` | list and order of active tasks |

`keystore/dynamicbar.jks` | signs the APK: keep this file safe; it is required to install updates over the current version.
