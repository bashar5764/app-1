package io.openmoney.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.openmoney.app.core.money.CalculatorEngine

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
    modifier: Modifier = Modifier
) {
    val hasOp = CalculatorEngine.hasOperator(expression)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OpButton("÷", Modifier.weight(1f)) { onExpressionChange(CalculatorEngine.appendOperator(expression, '÷')) }
            DigitButton("7", Modifier.weight(1f)) { onExpressionChange(CalculatorEngine.appendDigit(expression, '7')) }
            DigitButton("8", Modifier.weight(1f)) { onExpressionChange(CalculatorEngine.appendDigit(expression, '8')) }
            DigitButton("9", Modifier.weight(1f)) { onExpressionChange(CalculatorEngine.appendDigit(expression, '9')) }
            FilledTonalButton(
                onClick = { onExpressionChange(CalculatorEngine.backspace(expression)) },
                modifier = Modifier.weight(1f).height(52.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.AutoMirrored.Rounded.Backspace, contentDescription = "Backspace")
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OpButton("×", Modifier.weight(1f)) { onExpressionChange(CalculatorEngine.appendOperator(expression, '×')) }
            DigitButton("4", Modifier.weight(1f)) { onExpressionChange(CalculatorEngine.appendDigit(expression, '4')) }
            DigitButton("5", Modifier.weight(1f)) { onExpressionChange(CalculatorEngine.appendDigit(expression, '5')) }
            DigitButton("6", Modifier.weight(1f)) { onExpressionChange(CalculatorEngine.appendDigit(expression, '6')) }
            OpButton("C", Modifier.weight(1f)) { onExpressionChange("") }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OpButton("-", Modifier.weight(1f)) { onExpressionChange(CalculatorEngine.appendOperator(expression, '-')) }
            DigitButton("1", Modifier.weight(1f)) { onExpressionChange(CalculatorEngine.appendDigit(expression, '1')) }
            DigitButton("2", Modifier.weight(1f)) { onExpressionChange(CalculatorEngine.appendDigit(expression, '2')) }
            DigitButton("3", Modifier.weight(1f)) { onExpressionChange(CalculatorEngine.appendDigit(expression, '3')) }
            OpButton("%", Modifier.weight(1f)) { onExpressionChange(CalculatorEngine.applyPercent(expression)) }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OpButton("+", Modifier.weight(1f)) { onExpressionChange(CalculatorEngine.appendOperator(expression, '+')) }
            DigitButton(".", Modifier.weight(1f), enabled = decimals > 0) {
                onExpressionChange(CalculatorEngine.appendDecimal(expression))
            }
            DigitButton("0", Modifier.weight(1f)) { onExpressionChange(CalculatorEngine.appendDigit(expression, '0')) }
            Button(
                onClick = {
                    if (hasOp) {
                        onExpressionChange(CalculatorEngine.evaluateToDisplay(expression, decimals))
                    } else {
                        onConfirm()
                    }
                },
                modifier = Modifier.weight(2f).height(52.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = accentColor)
            ) {
                if (hasOp) {
                    Text("=", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                } else {
                    Icon(Icons.Rounded.Check, contentDescription = "Save")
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
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    ) {
        Text(label, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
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
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer
        )
    ) {
        Text(label, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
}
