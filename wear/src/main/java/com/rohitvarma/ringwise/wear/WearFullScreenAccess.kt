package com.rohitvarma.ringwise.wear

import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.Process

/**
 * Whether the watch may bring its ringing screen up without the phone. A backup alarm fires from
 * a broadcast receiver, which Android does not let start activities; the full-screen notification
 * is the supported route. Wear OS has no settings page for that access; it can be granted with
 * `adb shell appops set com.rohitvarma.ringwise USE_FULL_SCREEN_INTENT allow`.
 *
 * Permission to use a full-screen intent and the system's decision to show one are separate, so
 * diagnostics record both the API answer and the raw app-op mode next to what each ring did.
 */
internal object WearFullScreenAccess {
    fun allowed(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
            context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    fun describe(context: Context): String {
        val mode = when (
            context.getSystemService(AppOpsManager::class.java).unsafeCheckOpNoThrow(
                FULL_SCREEN_INTENT_OP,
                Process.myUid(),
                context.packageName,
            )
        ) {
            AppOpsManager.MODE_ALLOWED -> "allow"
            AppOpsManager.MODE_IGNORED -> "ignore"
            AppOpsManager.MODE_ERRORED -> "deny"
            AppOpsManager.MODE_DEFAULT -> "default"
            AppOpsManager.MODE_FOREGROUND -> "foreground"
            else -> "unknown"
        }
        return "fullScreenApi=${if (allowed(context)) "allowed" else "denied"}; appOp=$mode; " +
            "assistantBound=${RingwiseVoiceInteractionService.ready}"
    }

    /** AppOpsManager's name for this op; the constant itself is hidden from apps. */
    private const val FULL_SCREEN_INTENT_OP = "android:use_full_screen_intent"
}
