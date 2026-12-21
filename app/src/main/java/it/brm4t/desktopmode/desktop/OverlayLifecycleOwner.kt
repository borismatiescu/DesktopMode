package it.brm4t.desktopmode.desktop

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner

/**
 * Compose ha bisogno di un Lifecycle e di un SavedStateRegistry.
 * Le finestre overlay del servizio non hanno un'Activity: li forniamo noi.
 */
class OverlayLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    private var restored = false

    fun start() {
        if (registry.currentState == Lifecycle.State.DESTROYED) return
        if (!restored) {
            restored = true
            savedState.performRestore(null)
        }
        registry.currentState = Lifecycle.State.RESUMED
    }

    /** Fermo ma riavviabile (es. plancia chiusa che può essere riaperta). */
    fun stop() {
        if (registry.currentState.isAtLeast(Lifecycle.State.CREATED)) registry.currentState = Lifecycle.State.CREATED
    }

    fun destroy() {
        // Da INITIALIZED non si può passare a DESTROYED (LifecycleRegistry lancia un'eccezione).
        if (registry.currentState.isAtLeast(Lifecycle.State.CREATED)) registry.currentState = Lifecycle.State.DESTROYED
    }
}
