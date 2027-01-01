# Rewarded unlock on Android (not released, switched off on the server)

"Watch a short ad to open this episode", next to the app's own way in (coins, a pass, waiting). Server side:
gully-offerwall `docs/unlock-ads.md`, switch `UNLOCK_ADS` (off). Nothing here is published to Maven.

## How it fits together

1. The viewer taps your button. It says it is an ad.
2. Your app asks YOUR server for a session. Your server signs it with the partner secret (`usk_...`). The app never holds
   that secret.
3. `SwoopUnlock.load(session)` asks Swoop for one ad. No ad, cap reached, network down: you get `null` and a reason, and
   you show your own way in. That is a normal answer, not an error.
4. `SwoopUnlock.show(activity, ad)` plays it full screen: "Ad" label and advertiser name all the time, seconds left,
   sound button, Close from the first second (it asks once; closing opens nothing and costs nothing).
5. At the end Swoop's server counts the view and sends your server a signed message. Your server opens the episode.
6. The app gets `UnlockResult.Completed`. Treat it as "ask my server now", never as proof.

```kotlin
Swoop.init(this, "pk_...")                       // once, as before
SwoopUnlock.load(sessionFromMyServer) { ad, reason ->
    if (ad == null) return@load showOwnWayIn(reason)
    SwoopUnlock.show(this, ad) { result ->
        if (result is UnlockResult.Completed) askMyServerIfOpen()
    }
}
```

No new permission, no ad id, nothing stored on the phone. An ad can be shown for 9 minutes after it loaded.

## Mediation

Two small modules, both rewarded only. The app brings its own Google or AppLovin SDK.

| | AdMob custom event | AppLovin MAX custom network |
|---|---|---|
| Module | `:adapter-admob` | `:adapter-applovin` |
| Class name for the dashboard | `xyz.swoopads.adapter.admob.SwoopAdMobAdapter` | `com.applovin.mediation.adapters.SwoopMediationAdapter` |
| Where | Mediation, your rewarded group, Add custom event | MAX, Mediation, Manage, Networks, Custom Network (SDK) |
| Parameter | any placement name | placement id of the ad unit |
| Checked against | play-services-ads 25.6.0 | applovin-sdk 13.7.2 |

The adapter has no session of its own, so the app gives it one:

```kotlin
SwoopUnlock.sessionProvider = { placement, done ->
    myServer.unlockSession(currentEpisode) { session -> done(session) }   // null = no fill, the next network is asked
}
```

Custom networks take no part in bidding on either platform: they sit in the waterfall at a fixed price you enter.
The reward callback of AdMob or MAX is for the screen only; the unlock is still your server's, from Swoop's signed message.

## Try it with the test page

The Android SDK calls https only, so the two local test servers need an https address each (a tunnel of your choice).

```
# gully-offerwall, api folder
API_PUBLIC=https://<api tunnel> SITE_PUBLIC=https://<site tunnel> npx tsx scripts/unlock-demo.ts
# this repo, android folder
./gradlew :sample:assembleDebug -PswoopDemoApi=https://<api tunnel> -PswoopDemoSite=https://<site tunnel>
```

The sample then shows "Episode 9 is locked" with two buttons: the ad, and coins. Show, app and clip are made up.

## What has been checked, and what has not

Checked:
- `:swoop` and both adapters compile with Kotlin 2.1.20 against android-36, play-services-ads-api 25.6.0 and
  applovin-sdk 13.7.2 (one direct compiler run, 2026-12-31). The adapter signatures were read from those two files.
- `UnlockTest` (5 tests: reading the server's answer, refusing a bad one, quarter order, bodies) passes on the JVM.

Not checked yet:
- No Gradle build of this branch (AAR, sample APK, manifest merge, lint, R8 keep rules).
- Never run on an emulator or a real phone: video playback, the timing of quarters against the server's clock,
  rotation, a call coming in, app sent to the background, slow network, Back, TalkBack, small screens.
- The two adapters have never been loaded by AdMob or MAX (no test ad unit, no dashboard entry).
- iOS: nothing written for this format. Swift unit and both iOS adapters are still to do.
- React Native, Flutter and Unity wrappers: not written for this format.
