package io.openmoney.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel

/**
 * Process-memory-only session state holder (deliberately NOT backed by SavedStateHandle / Bundle).
 * - Survives configuration changes (rotation, theme/locale switch).
 * - Resets on background process death, guaranteeing PIN re-lock when Android kills the process.
 */
class OpenMoneySessionViewModel : ViewModel() {
    var unlocked by mutableStateOf(false)
    var biometricPromptAttempted by mutableStateOf(false)
    var suppressNextBackgroundLock by mutableStateOf(false)

    fun resetOnLock() {
        unlocked = false
        biometricPromptAttempted = false
    }
}
