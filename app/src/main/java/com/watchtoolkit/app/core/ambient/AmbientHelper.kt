package com.watchtoolkit.app.core.ambient

import android.app.Activity
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.LifecycleOwner
import androidx.wear.ambient.AmbientLifecycleObserver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

@Immutable
data class AmbientModeState(
    val isAmbient: Boolean = false,
    val burnInProtection: Boolean = false,
    val lowBitAmbient: Boolean = false,
    val ambientTick: Long = 0L
)

val LocalAmbientState = staticCompositionLocalOf { AmbientModeState() }

class AmbientStateController(activity: Activity, lifecycleOwner: LifecycleOwner) {
    private val _state = MutableStateFlow(AmbientModeState())
    val state: StateFlow<AmbientModeState> = _state.asStateFlow()

    private val observer = AmbientLifecycleObserver(
        activity,
        object : AmbientLifecycleObserver.AmbientLifecycleCallback {
            override fun onEnterAmbient(ambientDetails: AmbientLifecycleObserver.AmbientDetails) {
                _state.value = AmbientModeState(
                    isAmbient = true,
                    burnInProtection = ambientDetails.burnInProtectionRequired,
                    lowBitAmbient = ambientDetails.deviceHasLowBitAmbient,
                    ambientTick = _state.value.ambientTick + 1L
                )
            }

            override fun onUpdateAmbient() {
                _state.update { it.copy(ambientTick = it.ambientTick + 1L) }
            }

            override fun onExitAmbient() {
                _state.value = AmbientModeState(isAmbient = false)
            }
        }
    )

    init {
        lifecycleOwner.lifecycle.addObserver(observer)
    }

    fun isAmbientNow(): Boolean = observer.isAmbient
}
