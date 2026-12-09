package com.streamvault.app

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.streamvault.domain.manager.ParentalControlManager

/**
 * Registered on the process lifecycle: when the whole app is no longer visible (Home, another app,
 * screensaver) every PIN unlock is dropped. Configuration changes and in-app navigation never stop
 * the process lifecycle, so they do not trigger this.
 */
internal class ParentalRelockObserver(
    private val parentalControlManager: () -> ParentalControlManager
) : DefaultLifecycleObserver {
    override fun onStop(owner: LifecycleOwner) {
        parentalControlManager().clearUnlockedCategories()
    }
}
