# Dynamic Bar

App Android (12 o successivo) che riproduce la barra dinamica di quattro sistemi, a scelta: ColorOS 17
(OPPO), One UI 9.5 (Samsung), OriginOS 7 (vivo) e HarmonyOS (Huawei). Capsula attorno alla fotocamera, scorrimento tra
le attività, schede e isola nella schermata di blocco. Posizione e comportamento si regolano per
ogni stile; che cosa mostrare vale per tutti. Kotlin, nessuna libreria esterna.

    ./gradlew assembleRelease     # app/build/outputs/apk/release/app-release.apk
    ./gradlew testDebugUnitTest

| File | Cosa fa |
| --- | --- |
| `BarView.kt`, `BarContent.kt` | ColorOS 17, e la base degli altri stili: movimenti presi dal video, gesti, contenuto |
| `OneBarView.kt`, `OneContent.kt` | One UI 9.5: capsule che si spingono, schede a mazzo |
| `OriginBarView.kt`, `OriginContent.kt` | OriginOS 7: goccia accanto alla capsula, scheda attorno alla fotocamera |
| `HarmonyBarView.kt`, `HarmonyContent.kt` | HarmonyOS: goccia a destra della fotocamera, schede che ne sgocciolano fuori |
| `MainActivity.kt`, `Page.kt`, `Ui.kt` | interfaccia in Material 3 Expressive: tre schede, gruppi di righe, interruttori e cursori |
| `Style.kt`, `StyleActivity.kt` | elenco degli stili e schermata per sceglierli |
| `BarService.kt`, `Frost.kt` | finestra sopra lo schermo e sfocatura dello sfondo |
| `NotificationReader.kt` | riconosce timer, download, chiamate e il resto dalle notifiche |
| `NotificationSource.kt` | ascolta notifiche e lettori musicali |
| `QuickPanel.kt` | pannello che si apre toccando il centro vuoto |
| `ReplyActivity.kt`, `FavoritesActivity.kt`, `AppsActivity.kt`, `BarTile.kt` | risposta ai messaggi, app del pannello, scelta per app, interruttore nella tendina |
| `SystemSource.kt` | batteria, cuffie, Wi-Fi, suoneria, torcia |
| `Live.kt` | elenco e ordine delle attività |

`keystore/dynamicbar.jks` firma l'APK: conservalo, serve per installare gli aggiornamenti sopra la
versione attuale.
