package com.codex.innisfreeattendance;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class LoginConfirmationReceiver extends BroadcastReceiver {
    static final String EXTRA_CONFIRMATION = "login_confirmation";

    @Override
    public void onReceive(Context context, Intent intent) {
        AttendanceAccessibilityService.confirmManualLogin(intent.getLongExtra(EXTRA_CONFIRMATION, 0));
    }
}
