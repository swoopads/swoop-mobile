package com.applovin.mediation.adapters

import android.app.Activity
import com.applovin.mediation.adapter.MaxAdapter
import com.applovin.mediation.adapter.MaxAdapterError
import com.applovin.mediation.adapter.MaxRewardedAdapter
import com.applovin.mediation.adapter.listeners.MaxRewardedAdapterListener
import com.applovin.mediation.adapter.parameters.MaxAdapterInitializationParameters
import com.applovin.mediation.adapter.parameters.MaxAdapterResponseParameters
import com.applovin.sdk.AppLovinSdk
import xyz.swoopads.sdk.SwoopUnlock
import xyz.swoopads.sdk.UnlockResult

/**
 * AppLovin MAX custom network adapter for the Swoop rewarded unlock (rewarded format only).
 *
 * MAX: Mediation > Manage > Networks > add a Custom Network, type SDK.
 * Android adapter class name: `com.applovin.mediation.adapters.SwoopMediationAdapter`. The placement id you enter on the ad
 * unit comes back in [SwoopUnlock.sessionProvider]; the app answers with a session its server signed.
 * Custom networks take no part in bidding: set a fixed CPM in the waterfall.
 *
 * Load only ASKS whether there is an ad (nothing starts on Swoop's server, no clock runs, no money is set aside). The ad
 * starts at show, with a fresh session from the provider: MAX may show long after it loaded.
 *
 * The reward callback here is for the screen. The unlock itself is your server's, from Swoop's signed message.
 */
class SwoopMediationAdapter(sdk: AppLovinSdk) : MediationAdapterBase(sdk), MaxRewardedAdapter {
    private var loaded = false

    override fun initialize(parameters: MaxAdapterInitializationParameters?, activity: Activity?, onCompletionListener: MaxAdapter.OnCompletionListener) {
        onCompletionListener.onCompletion(MaxAdapter.InitializationStatus.DOES_NOT_APPLY, null) // nothing to start
    }

    override fun getSdkVersion() = "0.1.0"
    override fun getAdapterVersion() = "0.1.0.0"
    override fun onDestroy() { loaded = false }

    override fun loadRewardedAd(parameters: MaxAdapterResponseParameters, activity: Activity?, listener: MaxRewardedAdapterListener) {
        val provider = SwoopUnlock.sessionProvider ?: return listener.onRewardedAdLoadFailed(MaxAdapterError.INTERNAL_ERROR)
        provider(parameters.thirdPartyAdPlacementId.orEmpty()) session@{ session ->
            if (session.isNullOrEmpty()) return@session listener.onRewardedAdLoadFailed(MaxAdapterError.NO_FILL)
            SwoopUnlock.available(session) { ok, _ ->
                if (!ok) return@available listener.onRewardedAdLoadFailed(MaxAdapterError.NO_FILL)
                loaded = true
                listener.onRewardedAdLoaded()
            }
        }
    }

    override fun showRewardedAd(parameters: MaxAdapterResponseParameters, activity: Activity?, listener: MaxRewardedAdapterListener) {
        val provider = SwoopUnlock.sessionProvider
        if (!loaded || provider == null) return listener.onRewardedAdDisplayFailed(MaxAdapterError.AD_NOT_READY)
        loaded = false // one show per load
        configureReward(parameters)
        // a session for NOW: the one of the load may be too old, and the ad starts here
        provider(parameters.thirdPartyAdPlacementId.orEmpty()) session@{ session ->
            if (session.isNullOrEmpty()) return@session listener.onRewardedAdDisplayFailed(MaxAdapterError.AD_NOT_READY)
            var shown = false
            SwoopUnlock.showSession(
                activity ?: applicationContext, session,
                onShown = { shown = true; listener.onRewardedAdDisplayed() },
                onClick = { listener.onRewardedAdClicked() },
            ) { result ->
                when (result) {
                    is UnlockResult.Completed -> { listener.onUserRewarded(reward); listener.onRewardedAdHidden() }
                    is UnlockResult.Closed, is UnlockResult.Failed -> if (shown) listener.onRewardedAdHidden() else listener.onRewardedAdDisplayFailed(MaxAdapterError.UNSPECIFIED)
                }
            }
        }
    }
}
