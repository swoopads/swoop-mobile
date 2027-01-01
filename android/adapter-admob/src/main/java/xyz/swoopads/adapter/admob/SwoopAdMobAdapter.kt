package xyz.swoopads.adapter.admob

import android.content.Context
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.VersionInfo
import com.google.android.gms.ads.mediation.Adapter
import com.google.android.gms.ads.mediation.InitializationCompleteCallback
import com.google.android.gms.ads.mediation.MediationAdLoadCallback
import com.google.android.gms.ads.mediation.MediationConfiguration
import com.google.android.gms.ads.mediation.MediationRewardedAd
import com.google.android.gms.ads.mediation.MediationRewardedAdCallback
import com.google.android.gms.ads.mediation.MediationRewardedAdConfiguration
import xyz.swoopads.sdk.SwoopUnlock
import xyz.swoopads.sdk.UnlockResult

/**
 * AdMob custom event for the Swoop rewarded unlock (rewarded format only).
 *
 * AdMob: Mediation > your rewarded group > Add custom event. Class name: `xyz.swoopads.adapter.admob.SwoopAdMobAdapter`.
 * Parameter: any placement name; the app gets it back in [SwoopUnlock.sessionProvider] and answers with a session its
 * server signed. Without a provider, or without a session, the adapter answers "no fill" and the next network is asked.
 *
 * Load only ASKS whether there is an ad (nothing starts on Swoop's server, no clock runs, no money is set aside). The ad
 * starts at show, with a fresh session from the provider: AdMob may show long after it loaded.
 *
 * The reward callback here is for the screen. The unlock itself is your server's, from Swoop's signed message.
 */
class SwoopAdMobAdapter : Adapter(), MediationRewardedAd {
    private companion object {
        const val DOMAIN = "xyz.swoopads"
        const val NO_PROVIDER = 101
        const val NO_SESSION = 102
        const val NO_FILL = 103
        const val NOT_READY = 104
        const val SHOW_FAILED = 105
    }

    private var placement: String? = null
    private var callback: MediationRewardedAdCallback? = null

    override fun initialize(context: Context, initializationCompleteCallback: InitializationCompleteCallback, mediationConfigurations: List<MediationConfiguration>) {
        initializationCompleteCallback.onInitializationSucceeded() // nothing to start: no ad id, no storage
    }

    override fun getVersionInfo() = VersionInfo(0, 1, 0)
    override fun getSDKVersionInfo() = VersionInfo(0, 1, 0)

    override fun loadRewardedAd(
        mediationRewardedAdConfiguration: MediationRewardedAdConfiguration,
        callback: MediationAdLoadCallback<MediationRewardedAd, MediationRewardedAdCallback>,
    ) {
        val placement = mediationRewardedAdConfiguration.serverParameters.getString(MediationConfiguration.CUSTOM_EVENT_SERVER_PARAMETER_FIELD).orEmpty()
        val provider = SwoopUnlock.sessionProvider
            ?: return callback.onFailure(AdError(NO_PROVIDER, "Set SwoopUnlock.sessionProvider before loading.", DOMAIN))
        provider(placement) session@{ session ->
            if (session.isNullOrEmpty()) return@session callback.onFailure(AdError(NO_SESSION, "No session from the app's server.", DOMAIN))
            SwoopUnlock.available(session) { ok, reason ->
                if (!ok) return@available callback.onFailure(AdError(NO_FILL, "No ad: ${reason ?: "no_ad"}", DOMAIN))
                this.placement = placement
                this.callback = callback.onSuccess(this)
            }
        }
    }

    override fun showAd(context: Context) {
        val cb = callback
        val p = placement
        val provider = SwoopUnlock.sessionProvider
        if (p == null || provider == null) {
            cb?.onAdFailedToShow(AdError(NOT_READY, "The ad is not ready.", DOMAIN))
            return
        }
        placement = null // one show per load
        // a session for NOW: the one of the load may be too old, and the ad starts here
        provider(p) session@{ session ->
            if (session.isNullOrEmpty()) return@session run { cb?.onAdFailedToShow(AdError(NO_SESSION, "No session from the app's server.", DOMAIN)) }
            var shown = false
            SwoopUnlock.showSession(
                context, session,
                onShown = { shown = true; cb?.onAdOpened(); cb?.reportAdImpression(); cb?.onVideoStart() },
                onClick = { cb?.reportAdClicked() },
            ) { result ->
                when (result) {
                    is UnlockResult.Completed -> { cb?.onVideoComplete(); cb?.onUserEarnedReward(); cb?.onAdClosed() }
                    is UnlockResult.Closed -> if (shown) cb?.onAdClosed() else cb?.onAdFailedToShow(AdError(SHOW_FAILED, "Closed before it started.", DOMAIN))
                    is UnlockResult.Failed -> if (shown) cb?.onAdClosed() else cb?.onAdFailedToShow(AdError(SHOW_FAILED, result.reason, DOMAIN))
                }
            }
        }
    }
}
