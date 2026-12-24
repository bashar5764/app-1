package io.openmoney.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.openmoney.app.R
import io.openmoney.app.core.money.CalculatorEngine
import io.openmoney.app.ui.theme.LocalFinanceColors

/**
 * Signature 1Money built-in calculator numpad.
 * Lets users compute expressions like 15.50+8.25×2 directly while logging transactions.
 */
@Composable
fun CalculatorNumpad(
    expression: String,
    decimals: Int,
    accentColor: Color,
    onExpressionChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onError: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val hasOp = CalculatorEngine.hasOperator(expression)
    val financeColors = LocalFinanceColors.current
    val haptic = LocalHapticFeedback.current

    fun tap(action: () -> Unit) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        action()
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OpButton("÷", Modifier.weight(1f)) { tap { onExpressionChange(CalculatorEngine.appendOperator(expression, '÷')) } }
            DigitButton("7", Modifier.weight(1f)) { tap { onExpressionChange(CalculatorEngine.appendDigit(expression, '7')) } }
            DigitButton("8", Modifier.weight(1f)) { tap { onExpressionChange(CalculatorEngine.appendDigit(expression, '8')) } }
            DigitButton("9", Modifier.weight(1f)) { tap { onExpressionChange(CalculatorEngine.appendDigit(expression, '9')) } }
            FilledTonalButton(
                onClick = { tap { onExpressionChange(CalculatorEngine.backspace(expression)) } },
                modifier = Modifier.weight(1f).height(52.dp),
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(0.dp)
            ) {
                Icon(Icons.AutoMirrored.Rounded.Backspace, contentDescription = stringResource(R.string.backspace))
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OpButton("×", Modifier.weight(1f)) { tap { onExpressionChange(CalculatorEngine.appendOperator(expression, '×')) } }
            DigitButton("4", Modifier.weight(1f)) { tap { onExpressionChange(CalculatorEngine.appendDigit(expression, '4')) } }
            DigitButton("5", Modifier.weight(1f)) { tap { onExpressionChange(CalculatorEngine.appendDigit(expression, '5')) } }
            DigitButton("6", Modifier.weight(1f)) { tap { onExpressionChange(CalculatorEngine.appendDigit(expression, '6')) } }
            OpButton("C", Modifier.weight(1f)) { tap { onExpressionChange("") } }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OpButton("-", Modifier.weight(1f)) { tap { onExpressionChange(CalculatorEngine.appendOperator(expression, '-')) } }
            DigitButton("1", Modifier.weight(1f)) { tap { onExpressionChange(CalculatorEngine.appendDigit(expression, '1')) } }
            DigitButton("2", Modifier.weight(1f)) { tap { onExpressionChange(CalculatorEngine.appendDigit(expression, '2')) } }
            DigitButton("3", Modifier.weight(1f)) { tap { onExpressionChange(CalculatorEngine.appendDigit(expression, '3')) } }
            OpButton("%", Modifier.weight(1f)) { tap { onExpressionChange(CalculatorEngine.applyPercent(expression, decimals)) } }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OpButton("+", Modifier.weight(1f)) { tap { onExpressionChange(CalculatorEngine.appendOperator(expression, '+')) } }
            DigitButton(".", Modifier.weight(1f), enabled = decimals > 0) {
                tap { onExpressionChange(CalculatorEngine.appendDecimal(expression)) }
            }
            DigitButton("0", Modifier.weight(1f)) { tap { onExpressionChange(CalculatorEngine.appendDigit(expression, '0')) } }
            Button(
                onClick = {
                    tap {
                        if (hasOp) {
                            val evaluated = CalculatorEngine.evaluateToDisplayOrNull(expression, decimals)
                            if (evaluated != null) {
                                onExpressionChange(evaluated)
                            } else {
                                onError?.invoke()
                            }
                        } else {
                            onConfirm()
                        }
                    }
                },
                modifier = Modifier.weight(2f).height(52.dp),
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(0.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = accentColor,
                    contentColor = financeColors.onAccent
                )
            ) {
                if (hasOp) {
                    Text("=", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                } else {
                    Icon(Icons.Rounded.Check, contentDescription = stringResource(R.string.save))
                }
            }
        }
    }
}

@Composable
private fun DigitButton(
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(52.dp),
        shape = RoundedCornerShape(14.dp),
        contentPadding = PaddingValues(0.dp),
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    ) {
        Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun OpButton(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier.height(52.dp),
        shape = RoundedCornerShape(14.dp),
        contentPadding = PaddingValues(0.dp),
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer
        )
    ) {
        Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}
