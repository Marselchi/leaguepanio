package com.lolremote.ui.readycheck

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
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
import com.lolremote.ui.theme.BgDark
import com.lolremote.ui.theme.CrimsonRed
import com.lolremote.ui.theme.EmeraldGreen
import com.lolremote.ui.theme.HextechGold
import kotlinx.coroutines.delay
import kotlin.math.ceil
import kotlin.math.max

@Composable
fun ReadyCheckOverlay(
    readyCheck: ReadyCheckDto,
    lastError: String?,
    onAccept: () -> Unit,
    onDecline: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    var submitted by remember(readyCheck.state, readyCheck.playerResponse, lastError) {
        mutableStateOf(
            lastError == null &&
                readyCheck.playerResponse != "None" &&
                readyCheck.playerResponse.isNotBlank()
        )
    }

    val totalMs = max(1000L, (readyCheck.timerSeconds * 1000.0).toLong())
    var remainingMs by remember(readyCheck.timeRemainingMs) {
        mutableLongStateOf(readyCheck.timeRemainingMs)
    }

    LaunchedEffect(readyCheck.timeRemainingMs) {
        val start = System.currentTimeMillis()
        while (remainingMs > 0L) {
            val elapsed = System.currentTimeMillis() - start
            remainingMs = max(0L, readyCheck.timeRemainingMs - elapsed)
            delay(100L)
        }
    }

    val progress = (remainingMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
    val secondsDisplay = ceil(remainingMs / 1000.0).toInt()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark.copy(alpha = 0.96f))
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(24.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "МАТЧ НАЙДЕН",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.ExtraBold,
                color = HextechGold
            )

            Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.size(156.dp),
                    strokeWidth = 10.dp,
                    color = HextechGold,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
                Text(
                    text = "${secondsDisplay}с",
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold
                )
            }

            if (lastError != null) {
                Text(
                    text = lastError,
                    style = MaterialTheme.typography.bodyMedium,
                    color = CrimsonRed
                )
            } else if (submitted || readyCheck.playerResponse != "None") {
                Text(
                    text = "Ответ: ${
                        when (readyCheck.playerResponse) {
                            "Accepted" -> "Принято"
                            "Declined" -> "Отклонено"
                            else -> "Отправлено"
                        }
                    }",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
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
                    .height(64.dp)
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
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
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
