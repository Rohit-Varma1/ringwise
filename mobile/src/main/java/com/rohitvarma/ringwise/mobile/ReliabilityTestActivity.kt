package com.rohitvarma.ringwise.mobile

import android.os.Bundle
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rohitvarma.ringwise.mobile.data.AppThemePreferences
import com.rohitvarma.ringwise.mobile.runtime.ReliabilityTestNotifications
import com.rohitvarma.ringwise.mobile.runtime.ReliabilityTestPreferences
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class ReliabilityTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Palette.applyTheme(AppThemePreferences(this).load())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        setContent {
            ReliabilityTestTheme {
                val status = ReliabilityTestPreferences(this).load()
                ReliabilityTestDeliveredScreen(
                    scheduled = status.scheduledAt?.atZone(ZoneId.systemDefault())
                        ?.format(TEST_DATE_TIME),
                    delivered = status.deliveredAt?.atZone(ZoneId.systemDefault())
                        ?.format(TEST_DATE_TIME),
                    onDismiss = ::dismissTest,
                )
                BackHandler(onBack = ::dismissTest)
            }
        }
    }

    private fun dismissTest() {
        ReliabilityTestNotifications.dismiss(this)
        finishAndRemoveTask()
    }
}

@Composable
private fun ReliabilityTestDeliveredScreen(
    scheduled: String?,
    delivered: String?,
    onDismiss: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .themeBackdrop()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Palette.Surface, RoundedCornerShape(30.dp))
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("✓", color = Palette.Mint, fontSize = 54.sp, fontWeight = FontWeight.Black)
            Text(
                "Reliability test delivered",
                color = Palette.TextPrimary,
                fontSize = 24.sp,
                fontWeight = FontWeight.Black,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "Android delivered Ringwise's exact test alarm on this phone.",
                color = Palette.TextSecondary,
                fontSize = 14.sp,
            )
            scheduled?.let {
                Spacer(Modifier.height(18.dp))
                Text("Scheduled · $it", color = Palette.TextMuted, fontSize = 12.sp)
            }
            delivered?.let {
                Text("Delivered · $it", color = Palette.Mint, fontSize = 12.sp)
            }
            Spacer(Modifier.height(24.dp))
            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().height(54.dp),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Palette.SkyBright,
                    contentColor = Palette.Base,
                ),
            ) {
                Text("Dismiss test", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun ReliabilityTestTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.SkyBright,
            background = Palette.Base,
            surface = Palette.Surface,
            onSurface = Palette.TextPrimary,
        ),
        content = content,
    )
}

private val TEST_DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d · h:mm:ss a")
