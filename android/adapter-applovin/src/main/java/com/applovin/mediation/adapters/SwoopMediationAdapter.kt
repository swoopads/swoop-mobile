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
import xyz.swoopads.sdk.UnlockAd
import xyz.swoopads.sdk.UnlockResult

/**
 * AppLovin MAX custom network adapter for the Swoop rewarded unlock (rewarded format only).
 *
 * MAX: Mediation > Manage > Networks > add a Custom Network, type SDK.
 * Android adapter class name: `com.applovin.mediation.adapters.SwoopMediationAdapter`. The placement id you enter on the ad
 * unit comes back in [SwoopUnlock.sessionProvider]; the app answers with a session its server signed.
 * Custom networks take no part in bidding: set a fixed CPM in the waterfall.
 *
 * The reward callback here is for the screen. The unlock itself is your server's, from Swoop's signed message.
 */
class SwoopMediationAdapter(sdk: AppLovinSdk) : MediationAdapterBase(sdk), MaxRewardedAdapter {
    private var ad: UnlockAd? = null

    override fun initialize(parameters: MaxAdapterInitializationParameters?, activity: Activity?, onCompletionListener: MaxAdapter.OnCompletionListener) {
        onCompletionListener.onCompletion(MaxAdapter.InitializationStatus.DOES_NOT_APPLY, null) // nothing to start
    }

    override fun getSdkVersion() = "0.1.0"
    override fun getAdapterVersion() = "0.1.0.0"
    override fun onDestroy() { ad = null }

    override fun loadRewardedAd(parameters: MaxAdapterResponseParameters, activity: Activity?, listener: MaxRewardedAdapterListener) {
        val provider = SwoopUnlock.sessionProvider ?: return listener.onRewardedAdLoadFailed(MaxAdapterError.INTERNAL_ERROR)
        provider(parameters.thirdPartyAdPlacementId.orEmpty()) session@{ session ->
            if (session.isNullOrEmpty()) return@session listener.onRewardedAdLoadFailed(MaxAdapterError.NO_FILL)
            SwoopUnlock.load(session) { loaded, _ ->
                if (loaded == null) return@load listener.onRewardedAdLoadFailed(MaxAdapterError.NO_FILL)
                ad = loaded
                listener.onRewardedAdLoaded()
            }
        }
    }

    override fun showRewardedAd(parameters: MaxAdapterResponseParameters, activity: Activity?, listener: MaxRewardedAdapterListener) {
        val a = ad
        if (a == null || !SwoopUnlock.isFresh(a)) return listener.onRewardedAdDisplayFailed(MaxAdapterError.AD_NOT_READY)
        ad = null
        configureReward(parameters)
        var shown = false
        SwoopUnlock.show(
            activity ?: applicationContext, a,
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
