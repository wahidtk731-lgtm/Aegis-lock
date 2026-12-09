package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.SpaceGroteskFamily
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Fully functional dark Calculator disguise screen.
 * Performs standard arithmetic normally; typing your Aegis Lock PIN (4–6 digits)
 * with no active math operator and pressing "=" silently unlocks the vault.
 */
@Composable
fun CalculatorDisguiseScreen(
    onTryUnlockPin: suspend (String) -> Boolean,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var display by remember { mutableStateOf("0") }
    var expressionLine by remember { mutableStateOf("") }
    var pendingOperand by remember { mutableStateOf<Double?>(null) }
    var pendingOp by remember { mutableStateOf<Char?>(null) }
    var resetOnNextDigit by remember { mutableStateOf(false) }

    fun formatNumber(value: Double): String {
        if (value.isNaN() || value.isInfinite()) return "Error"
        val roundedLong = value.toLong()
        return if (abs(value - roundedLong.toDouble()) < 1e-9 && abs(value) < 1e14) {
            roundedLong.toString()
        } else {
            val formatted = "%.8f".format(value).trimEnd('0').trimEnd('.')
            if (formatted == "-0") "0" else formatted
        }
    }

    fun applyOperation(a: Double, b: Double, op: Char): Double {
        return when (op) {
            '+' -> a + b
            '−' -> a - b
            '×' -> a * b
            '÷' -> if (b == 0.0) Double.NaN else a / b
            else -> b
        }
    }

    fun onDigit(digit: String) {
        if (display == "Error") {
            display = digit
            expressionLine = ""
            pendingOperand = null
            pendingOp = null
            resetOnNextDigit = false
            return
        }
        if (resetOnNextDigit) {
            display = digit
            resetOnNextDigit = false
        } else if (display == "0") {
            display = digit
        } else if (display.length < 14) {
            display += digit
        }
    }

    fun onDecimal() {
        if (resetOnNextDigit || display == "Error") {
            display = "0."
            resetOnNextDigit = false
        } else if (!display.contains('.')) {
            display += "."
        }
    }

    fun onClear() {
        display = "0"
        expressionLine = ""
        pendingOperand = null
        pendingOp = null
        resetOnNextDigit = false
    }

    fun onBackspace() {
        if (resetOnNextDigit || display == "Error") {
            display = "0"
            resetOnNextDigit = false
            return
        }
        display = if (display.length <= 1 || (display.length == 2 && display.startsWith("-"))) {
            "0"
        } else {
            display.dropLast(1)
        }
    }

    fun onToggleSign() {
        val v = display.toDoubleOrNull() ?: return
        if (v == 0.0) return
        display = formatNumber(-v)
    }

    fun onPercent() {
        val v = display.toDoubleOrNull() ?: return
        display = formatNumber(v / 100.0)
    }

    fun onOperator(op: Char) {
        val current = display.toDoubleOrNull() ?: return
        val existing = pendingOperand
        val existingOp = pendingOp
        val nextValue = if (existing != null && existingOp != null && !resetOnNextDigit) {
            applyOperation(existing, current, existingOp)
        } else {
            current
        }
        pendingOperand = if (nextValue.isNaN() || nextValue.isInfinite()) null else nextValue
        pendingOp = if (pendingOperand != null) op else null
        display = formatNumber(nextValue)
        expressionLine = if (pendingOperand != null) "${formatNumber(nextValue)} $op" else ""
        resetOnNextDigit = true
    }

    fun onEquals() {
        val raw = display.trim()
        // Secret vault unlock: pure 4–6 digit entry with no pending arithmetic operation
        if (pendingOp == null && raw.length in 4..6 && raw.all(Char::isDigit)) {
            scope.launch {
                val unlocked = onTryUnlockPin(raw)
                if (unlocked) {
                    onClear()
                }
            }
            return
        }

        val left = pendingOperand
        val op = pendingOp
        val right = display.toDoubleOrNull()
        if (left != null && op != null && right != null) {
            val res = applyOperation(left, right, op)
            expressionLine = "${formatNumber(left)} $op ${formatNumber(right)} ="
            display = formatNumber(res)
            pendingOperand = null
            pendingOp = null
            resetOnNextDigit = true
        }
    }

    val digitBg = Color(0xFF161D28)
    val funcBg = Color(0xFF232E3F)
    val opBg = Color(0xFF1B2B38)
    val equalsBg = Color(0xFF10B981)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF090C12))
            .safeDrawingPadding(),
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 460.dp)
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.Bottom
        ) {
            // Readout area
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 8.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.Bottom,
                horizontalAlignment = Alignment.End
            ) {
                if (expressionLine.isNotEmpty()) {
                    Text(
                        text = expressionLine,
                        fontFamily = SpaceGroteskFamily,
                        fontSize = 20.sp,
                        color = Color(0xFF8A99B0),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
                Text(
                    text = display,
                    fontFamily = SpaceGroteskFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = if (display.length > 10) 38.sp else 54.sp,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("calculator_display")
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 5x4 keypad grid
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CalcRow(
                    listOf(
                        CalcKeySpec("AC", funcBg, Color(0xFFFB7185), "calc_key_ac") { onClear() },
                        CalcKeySpec("⌫", funcBg, Color.White, "calc_key_back") { onBackspace() },
                        CalcKeySpec("%", funcBg, Color(0xFF34D399), "calc_key_pct") { onPercent() },
                        CalcKeySpec("÷", opBg, Color(0xFF34D399), "calc_key_div") { onOperator('÷') }
                    )
                )
                CalcRow(
                    listOf(
                        CalcKeySpec("7", digitBg, Color.White, "calc_key_7") { onDigit("7") },
                        CalcKeySpec("8", digitBg, Color.White, "calc_key_8") { onDigit("8") },
                        CalcKeySpec("9", digitBg, Color.White, "calc_key_9") { onDigit("9") },
                        CalcKeySpec("×", opBg, Color(0xFF34D399), "calc_key_mul") { onOperator('×') }
                    )
                )
                CalcRow(
                    listOf(
                        CalcKeySpec("4", digitBg, Color.White, "calc_key_4") { onDigit("4") },
                        CalcKeySpec("5", digitBg, Color.White, "calc_key_5") { onDigit("5") },
                        CalcKeySpec("6", digitBg, Color.White, "calc_key_6") { onDigit("6") },
                        CalcKeySpec("−", opBg, Color(0xFF34D399), "calc_key_sub") { onOperator('−') }
                    )
                )
                CalcRow(
                    listOf(
                        CalcKeySpec("1", digitBg, Color.White, "calc_key_1") { onDigit("1") },
                        CalcKeySpec("2", digitBg, Color.White, "calc_key_2") { onDigit("2") },
                        CalcKeySpec("3", digitBg, Color.White, "calc_key_3") { onDigit("3") },
                        CalcKeySpec("+", opBg, Color(0xFF34D399), "calc_key_add") { onOperator('+') }
                    )
                )
                CalcRow(
                    listOf(
                        CalcKeySpec("±", digitBg, Color.White, "calc_key_sign") { onToggleSign() },
                        CalcKeySpec("0", digitBg, Color.White, "calc_key_0") { onDigit("0") },
                        CalcKeySpec(".", digitBg, Color.White, "calc_key_dot") { onDecimal() },
                        CalcKeySpec("=", equalsBg, Color.White, "calc_key_eq") { onEquals() }
                    )
                )
            }
        }
    }
}

private data class CalcKeySpec(
    val label: String,
    val background: Color,
    val contentColor: Color,
    val tag: String,
    val onClick: () -> Unit
)

@Composable
private fun CalcRow(keys: List<CalcKeySpec>) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        keys.forEach { key ->
            Box(
                modifier = Modifier
                    .weight(1f)
                    .aspectRatio(1f)
                    .clip(CircleShape)
                    .background(key.background)
                    .clickable(onClick = key.onClick)
                    .testTag(key.tag),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = key.label,
                    fontFamily = SpaceGroteskFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 24.sp,
                    color = key.contentColor
                )
            }
        }
    }
}
