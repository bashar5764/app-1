package io.openmoney.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.openmoney.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.ceil

@Composable
fun LockScreen(
    biometricEnabled: Boolean,
    expectedPinLength: Int = 4,
    lockoutUntilMillis: Long = 0L,
    biometricAutoPromptAttempted: Boolean = false,
    biometricErrorMessage: String? = null,
    onMarkBiometricPromptAttempted: () -> Unit = {},
    onVerifyPin: suspend (String) -> Boolean,
    onFailedAttempt: suspend () -> Unit = {},
    onResetLockout: suspend () -> Unit = {},
    onRequestBiometric: () -> Unit,
    onUnlocked: () -> Unit
) {
    val pinLen = expectedPinLength.coerceIn(4, 6)
    var entered by rememberSaveable { mutableStateOf("") }
    var showError by rememberSaveable { mutableStateOf(false) }
    var isVerifying by remember { mutableStateOf(false) }
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    val remainingMillis = (lockoutUntilMillis - nowMillis).coerceAtLeast(0L)
    val isLockedOut = remainingMillis > 0L
    val remainingSeconds = if (isLockedOut) ceil(remainingMillis / 1000.0).toInt().coerceAtLeast(1) else 0

    LaunchedEffect(lockoutUntilMillis) {
        nowMillis = System.currentTimeMillis()
        while (lockoutUntilMillis > nowMillis) {
            delay(500L)
            nowMillis = System.currentTimeMillis()
        }
    }

    LaunchedEffect(biometricEnabled, biometricAutoPromptAttempted) {
        if (biometricEnabled && !biometricAutoPromptAttempted) {
            onMarkBiometricPromptAttempted()
            onRequestBiometric()
        }
    }

    fun pushDigit(d: String) {
        if (isVerifying || isLockedOut || entered.length >= pinLen) return
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        showError = false
        val next = entered + d
        entered = next
        if (next.length == pinLen) {
            isVerifying = true
            scope.launch {
                val ok = withContext(Dispatchers.Default) { onVerifyPin(next) }
                if (ok) {
                    onResetLockout()
                    onUnlocked()
                } else {
                    onFailedAttempt()
                    showError = true
                    entered = ""
                    nowMillis = System.currentTimeMillis()
                }
                isVerifying = false
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(44.dp)
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.enter_pin),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(16.dp))

            // PIN dot indicators match configured PIN length (4..6)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(pinLen) { idx ->
                    val filled = idx < entered.length
                    Box(
                        modifier = Modifier
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(
                                if (filled) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surfaceVariant
                            )
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            when {
                isLockedOut -> Text(
                    text = stringResource(R.string.pin_lockout_fmt, remainingSeconds),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center
                )
                showError -> Text(
                    text = stringResource(R.string.wrong_pin),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center
                )
                !biometricErrorMessage.isNullOrBlank() -> Text(
                    text = biometricErrorMessage,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center
                )
                else -> Spacer(Modifier.height(16.dp))
            }

            Spacer(Modifier.height(16.dp))

            val rows = listOf(
                listOf("1", "2", "3"),
                listOf("4", "5", "6"),
                listOf("7", "8", "9")
            )
            Column(
                modifier = Modifier.widthIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                rows.forEach { r ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        r.forEach { d ->
                            FilledTonalButton(
                                onClick = { pushDigit(d) },
                                enabled = !isLockedOut && !isVerifying,
                                modifier = Modifier.weight(1f).height(56.dp),
                                shape = RoundedCornerShape(16.dp),
                                contentPadding = PaddingValues(0.dp)
                            ) {
                                Text(d, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (biometricEnabled) {
                        FilledTonalButton(
                            onClick = onRequestBiometric,
                            enabled = !isVerifying,
                            modifier = Modifier.weight(1f).height(56.dp),
                            shape = RoundedCornerShape(16.dp),
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Icon(Icons.Rounded.Fingerprint, contentDescription = stringResource(R.string.unlock_with_biometrics))
                        }
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    FilledTonalButton(
                        onClick = { pushDigit("0") },
                        enabled = !isLockedOut && !isVerifying,
                        modifier = Modifier.weight(1f).height(56.dp),
                        shape = RoundedCornerShape(16.dp),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Text("0", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    }
                    FilledTonalButton(
                        onClick = { if (!isVerifying && entered.isNotEmpty()) entered = entered.dropLast(1) },
                        enabled = !isVerifying,
                        modifier = Modifier.weight(1f).height(56.dp),
                        shape = RoundedCornerShape(16.dp),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.Backspace,
                            contentDescription = stringResource(R.string.backspace)
                        )
                    }
                }
            }
        }
    }
}
