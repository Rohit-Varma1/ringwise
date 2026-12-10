package com.rohitvarma.ringwise.mobile.widget;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.ResultReceiver;

/** Test APK only. Java keeps this separate process independent of the target's Kotlin runtime. */
public class WidgetClickCaptureReceiver extends BroadcastReceiver {
    @Override
    @SuppressWarnings("deprecation")
    public void onReceive(Context context, Intent intent) {
        ResultReceiver reply = intent.getParcelableExtra("test_reply");
        if (reply == null) return;
        Bundle data = intent.getExtras() == null ? new Bundle() : new Bundle(intent.getExtras());
        data.putString("captured_action", intent.getAction());
        reply.send(0, data);
    }
}
