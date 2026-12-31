<p align="center">
  <img src="assets/dynamic-bar.png" alt="Dynamic Bar" width="600">
</p>

# Dynamic Bar

An Android app (version 12 or later) that replicates the "dynamic bar" feature from five different systems: ColorOS 17 (OPPO), One UI 9.5 (Samsung), OriginOS 7 (vivo), HarmonyOS (Huawei), and iOS (Apple). It includes a capsule around the camera, transitions between activities, cards, and an "island" view on the lock screen. Position and behavior can be customized for each style, while the content displayed remains consistent across all of them. Built with Kotlin; no external libraries used.

check my video: https://www.youtube.com/watch?v=FGScr_nTiKQ

Made by [@L_3o-n0t](https://www.youtube.com/@L_3o-n0t)

## New in 0.1.4 beta

- iOS style
- Siri in every style
- 17 options for the front camera: dot, hole, pill, drop, notch and more
- Guided first setup
- Tells you when there is a new version
- Notifications from Secure Folder and other profiles show as hidden content
- English and Italian

This is a beta: Siri's voice recognition does not work on every phone yet.

## Build

    ./gradlew assembleRelease # app/build/outputs/apk/release/app-release.apk
    ./gradlew testDebugUnitTest

| File | Function |
| --- | --- |
| `BarView.kt`, `BarContent.kt` | ColorOS 17, and the foundation for other styles: motion patterns derived from video, gestures, and content |
| `OneBarView.kt`, `OneContent.kt` | One UI 9.5: capsules that push against each other, stacked cards |
| `OriginBarView.kt`, `OriginContent.kt` | OriginOS 7: a "drop" shape next to the capsule, a card surrounding the camera |
| `HarmonyBarView.kt`, `HarmonyContent.kt` | HarmonyOS: a "drop" shape to the right of the camera, with cards "dripping" out from it |
| `IslandBarView.kt`, `IslandContent.kt` | iOS: an island that is always there, with a "drop" that splits off to the right |
| `Siri.kt`, `SiriView.kt`, `SiriGlass.kt`, `SiriStage.kt`, `SiriPage.kt` | Siri: from the call to the answer, its look and its settings |
| `Brain.kt`, `Vault.kt`, `SignIn.kt` | AI services (OpenAI and Claude formats), encrypted keys, sign-in with OpenRouter |
| `Hands.kt`, `Book.kt`, `SiriService.kt` | what Siri can do with the phone, and when it has to ask first |
| `Voice.kt`, `Scribe.kt`, `Wake.kt`, `VoiceActivity.kt` | listening, and "Hey Siri" in the owner's voice |
| `MainActivity.kt`, `Page.kt`, `Ui.kt` | Interface built with Material 3 Expressive: features three tabs, grouped rows, switches, and sliders |
| `Style.kt`, `StyleActivity.kt` | A list of available styles and a screen for selecting them |
| `Hole.kt`, `Eye.kt` | where the front camera is, and the shapes to choose from |
| `SetupActivity.kt` | first setup, shown once |
| `Updates.kt`, `UpdateActivity.kt` | looks for a newer release on GitHub and installs it |
| `BarService.kt`, `Frost.kt` | Manages an overlay window on top of the screen and applies a background blur |
| `NotificationReader.kt` | Detects timers, downloads, calls, and other events from system notifications |
| `NotificationSource.kt` | listens for notifications and music player status |
| `Profiles.kt` | recognizes Secure Folder and other profiles |
| `QuickPanel.kt` | panel that opens when tapping the empty center area |
| `ReplyActivity.kt`, `FavoritesActivity.kt`, `AppsActivity.kt`, `BarTile.kt` | message replies, panel apps, app selection, quick-settings tile |
| `SystemSource.kt` | battery, headphones, Wi-Fi, ringtone, flashlight |
| `Live.kt` | list and order of active tasks |

## Siri

Off until you turn it on (Style › Siri), then hold the empty center of the bar. It needs a key for an AI service, or an OpenRouter account. Controlling the phone is a second accessibility service that you turn on separately. While Siri is doing something, the text on the screen is sent to the AI service you chose; passwords never are. Before it sends, buys, deletes or allows anything, the app itself asks you.

The networks `words.net` and `voice.net` were trained on Google's Speech Commands dataset (Pete Warden, CC BY 4.0) and contain no recordings.

## Updates

The app looks at the latest release of this repository. The version has to be in the tag, the title or the APK's name (for example `v0.1.5`), and the APK has to be signed with the same key as the installed one.

The signing key is not in this repository: it is read from `~/.dynamicbar` (`signing.properties` and the file it names). Without it the release build is left unsigned.

---

Independent project, not affiliated with Apple, OPPO, Samsung, vivo, Huawei or Google. All trademarks belong to their owners.
