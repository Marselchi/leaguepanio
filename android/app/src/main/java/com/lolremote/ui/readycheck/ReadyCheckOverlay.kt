package com.lolremote.ui.readycheck

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lolremote.data.protocol.ReadyCheckDto
import com.lolremote.ui.theme.CrimsonRed
import com.lolremote.ui.theme.EmeraldGreen
import com.lolremote.ui.theme.HextechGold
import kotlinx.coroutines.delay
import kotlin.math.ceil
import kotlin.math.max

@Composable
fun ReadyCheckCard(
    readyCheck: ReadyCheckDto,
    lastError: String?,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    var submitted by remember(readyCheck.state, readyCheck.playerResponse, lastError) {
        mutableStateOf(
            lastError == null &&
                readyCheck.playerResponse != "None" &&
                readyCheck.playerResponse.isNotBlank()
        )
    }

    val totalMs = max(max(12_000L, readyCheck.timeRemainingMs), (readyCheck.timerSeconds * 1000.0).toLong())
    var remainingMs by remember(readyCheck.timeRemainingMs, readyCheck.state) {
        mutableLongStateOf(readyCheck.timeRemainingMs)
    }

    LaunchedEffect(readyCheck.timeRemainingMs, readyCheck.state) {
        val start = System.currentTimeMillis()
        while (remainingMs > 0L) {
            val elapsed = System.currentTimeMillis() - start
            remainingMs = max(0L, readyCheck.timeRemainingMs - elapsed)
            delay(100L)
        }
    }

    val progress = (remainingMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
    val secondsDisplay = ceil(remainingMs / 1000.0).toInt()

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(2.dp, HextechGold)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp)
        ) {
            Text(
                text = "МАТЧ НАЙДЕН",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                color = HextechGold
            )

            Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.size(132.dp),
                    strokeWidth = 9.dp,
                    color = if (secondsDisplay <= 4) CrimsonRed else HextechGold,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
                Text(
                    text = "${secondsDisplay}с",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            if (lastError != null) {
                Text(
                    text = lastError,
                    style = MaterialTheme.typography.bodySmall,
                    color = CrimsonRed
                )
            } else if (submitted || (readyCheck.playerResponse != "None" && readyCheck.playerResponse.isNotBlank())) {
                Text(
                    text = "Ответ: ${
                        when (readyCheck.playerResponse) {
                            "Accepted" -> "Принято"
                            "Declined" -> "Отклонено"
                            else -> "Отправлено"
                        }
                    }",
                    style = MaterialTheme.typography.titleSmall,
                    color = EmeraldGreen,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Button(
                onClick = {
                    submitted = true
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onAccept()
                },
                enabled = !submitted,
                colors = ButtonDefaults.buttonColors(
                    containerColor = EmeraldGreen,
                    contentColor = Color.Black
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp)
            ) {
                Text(
                    text = "ПРИНЯТЬ",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.ExtraBold
                )
            }

            OutlinedButton(
                onClick = {
                    submitted = true
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onDecline()
                },
                enabled = !submitted,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = CrimsonRed),
                border = BorderStroke(1.5.dp, CrimsonRed.copy(alpha = 0.7f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text(
                    text = "ОТКЛОНИТЬ",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
