package com.voxai.local.overlay

import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/**
 * Lifecycle for a window that is not an activity.
 *
 * [attach] moves the registry to resumed so a Compose view added to this
 * window produces frames. [destroy] runs when the windows are removed.
 */
class OverlayWindowScope : LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val models = ViewModelStore()
    private val saved = SavedStateRegistryController.create(this)
    private var restored = false
    private var destroyed = false

    override val lifecycle: Lifecycle = registry
    override val viewModelStore: ViewModelStore = models
    override val savedStateRegistry: SavedStateRegistry
        get() = saved.savedStateRegistry

    fun attach(view: View) {
        if (destroyed) return
        if (!restored) {
            saved.performAttach()
            saved.performRestore(null)
            restored = true
            registry.currentState = Lifecycle.State.CREATED
        }
        view.setViewTreeLifecycleOwner(this)
        view.setViewTreeViewModelStoreOwner(this)
        view.setViewTreeSavedStateRegistryOwner(this)
        registry.currentState = Lifecycle.State.RESUMED
    }

    fun destroy() {
        if (destroyed) return
        if (restored && registry.currentState.isAtLeast(Lifecycle.State.CREATED)) {
            registry.currentState = Lifecycle.State.DESTROYED
        }
        models.clear()
        destroyed = true
    }

    /** True after [destroy]. A new scope must be created before the next attach. */
    fun isDestroyed(): Boolean = destroyed
}
