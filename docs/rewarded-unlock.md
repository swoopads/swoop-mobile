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

**The episode opens only when YOUR server has received and verified Swoop's signed message** (or taken the view with its
one-time redeem call). Not on the app's callback, not on the reward callback of AdMob or MAX, not on anything the phone
says: a phone can be made to say anything. The last screen of the ad follows the same rule: it says "Your episode is
open" only when your server has answered that message, and "Your ad is counted" while it is still on its way.

`load` starts the ad on Swoop's server: its clock runs from then and the advertiser's money for one view is set aside
for ten minutes. So call `load` when the viewer has tapped, not when the screen opens. To show your button only when
there is an ad, ask first, which starts nothing:

```kotlin
SwoopUnlock.available(sessionFromMyServer) { available, reason -> adButton.isVisible = available }
```

It is a hint: `load` may still answer "no ad" a moment later, and then you show your own way in.

What the screen does for you: a spinner with Close until the clip plays (15 seconds at most, then `Failed("timeout")`);
progress calls that got no answer are sent again, in order; coming back from the background goes on where the clip was,
with the sound as the viewer left it, and never plays under the "Close the ad?" question; a change of theme, language or
font size does not end the ad. `show` answers exactly once; if the system never brings the screen up (the app went to
the background), it answers `Failed("not_shown")` after 5 seconds and the next `show` works.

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

The provider is called twice for one ad: at the network's "load" and again at "show". A mediation network loads long
before it shows, so the adapter's load only asks whether there is an ad (`available`: nothing starts, no clock, no money
set aside), and the ad starts at show with the fresh session of the second call. A session of the load would be too old
by then. No ad at show is reported to the network as "failed to show".

Custom networks take no part in bidding on either platform: they sit in the waterfall at a fixed price you enter.
The reward callback of AdMob or MAX is for the screen only. Do not open the episode on it: the unlock is your server's,
from Swoop's signed and verified message.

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
- `:swoop` and both adapters compile with Kotlin 2.2.21 against android-36, play-services-ads-api 25.6.0 and
  applovin-sdk 13.7.2 (one direct compiler run without Gradle, 2027-01-01, with a stand-in for the generated
  `BuildConfig`). The adapter signatures were read from those two files.
- `UnlockTest` (8 tests: reading the server's answer, refusing a bad one, quarter order, bodies, the answer of
  `available`, which calls are sent again, the words of the last screen) passes on the JVM.

Not checked yet:
- No Gradle build of this branch (AAR, sample APK, manifest merge, lint, R8 keep rules).
- Never run on an emulator or a real phone: video playback, the timing of quarters against the server's clock,
  rotation, a call coming in, app sent to the background, slow network, Back, TalkBack, small screens. That includes
  everything the screen is said to do above (one "shown", position and sound kept after the background, nothing playing
  under the close question, theme and language changes, the spinner and its timeout, `not_shown`): written and compiled,
  not seen working.
- The sample app changes were not compiled.
- The two adapters have never been loaded by AdMob or MAX (no test ad unit, no dashboard entry).
- iOS: nothing written for this format. Swift unit and both iOS adapters are still to do.
- React Native, Flutter and Unity wrappers: not written for this format.
