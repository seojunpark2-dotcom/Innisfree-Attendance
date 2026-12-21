package com.codex.innisfreeattendance;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.media.AudioAttributes;

public final class Notifier {
    // Android does not allow raising the importance of an existing channel.
    private static final String RESULT_CHANNEL_ID = "attendance_result_popup_v2";
    private static final String REMINDER_CHANNEL_ID = "attendance_reminder";
    private static final int MANUAL_LOGIN_NOTIFICATION = 2410;

    private Notifier() {}

    public static String resultChannelId() {
        return RESULT_CHANNEL_ID;
    }

    public static void createChannels(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        NotificationChannel result = new NotificationChannel(
                RESULT_CHANNEL_ID, "자동 출석 결과 팝업", NotificationManager.IMPORTANCE_HIGH);
        result.setDescription("자동 출석 완료 또는 실패 원인을 팝업으로 표시합니다.");
        manager.createNotificationChannel(result);
        manager.createNotificationChannel(new NotificationChannel(
                REMINDER_CHANNEL_ID, "예약 시각 출석 알림", NotificationManager.IMPORTANCE_DEFAULT));
    }

    public static void show(Context context, String title, String message) {
        showOnChannel(context, RESULT_CHANNEL_ID, title, message);
    }

    public static void showReminder(Context context, String title, String message) {
        showOnChannel(context, REMINDER_CHANNEL_ID, title, message);
    }

    public static void showActionHint(Context context, String message) {
        showOnChannel(context, RESULT_CHANNEL_ID, "이니스프리 로그인 필요", message, false, 0);
    }

    public static void confirmAccount(Context context, String label, long confirmation) {
        showOnChannel(context, RESULT_CHANNEL_ID, "이니스프리 직접 로그인 계정 확인",
                label + "으로 로그인했다면 아래에서 확인해 주세요.", false, confirmation);
    }

    public static void clearActionHint(Context context) {
        context.getSystemService(NotificationManager.class).cancel(MANUAL_LOGIN_NOTIFICATION);
    }

    public static boolean canShowConfirmation(Context context) {
        createChannels(context);
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        NotificationChannel channel = manager.getNotificationChannel(RESULT_CHANNEL_ID);
        return manager.areNotificationsEnabled() && channel != null
                && channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    public static void vibrateVerification(Context context) {
        Vibrator vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
        if (vibrator == null || !vibrator.hasVibrator()) return;
        VibrationEffect effect = VibrationEffect.createOneShot(1500L, VibrationEffect.DEFAULT_AMPLITUDE);
        AudioAttributes attributes = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
        vibrator.vibrate(effect, attributes);
    }

    private static void showOnChannel(Context context, String channelId, String title, String message) {
        showOnChannel(context, channelId, title, message, true, 0);
    }

    private static void showOnChannel(Context context, String channelId, String title, String message,
                                      boolean openDashboard, long confirmation) {
        createChannels(context);
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return;

        Intent open = openDashboard ? new Intent(context, MainActivity.class)
                : context.getPackageManager().getLaunchIntentForPackage(AttendanceAccessibilityService.TARGET);
        PendingIntent pending = open == null ? null : PendingIntent.getActivity(
                context, openDashboard ? 0 : 1, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = new Notification.Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(new android.app.Notification.BigTextStyle().bigText(message))
                .setPriority(channelId.equals(RESULT_CHANNEL_ID)
                        ? android.app.Notification.PRIORITY_HIGH
                        : android.app.Notification.PRIORITY_DEFAULT)
                .setContentIntent(pending)
                .setVisibility(android.app.Notification.VISIBILITY_PRIVATE)
                .setAutoCancel(openDashboard);
        if (confirmation != 0) {
            Intent confirm = new Intent(context, LoginConfirmationReceiver.class)
                    .putExtra(LoginConfirmationReceiver.EXTRA_CONFIRMATION, confirmation);
            PendingIntent action = PendingIntent.getBroadcast(context, (int) confirmation, confirm,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT);
            builder.addAction(new Notification.Action.Builder(null, "이 계정으로 출석", action).build());
        }
        int notificationId = openDashboard ? (int) (System.currentTimeMillis() & 0xfffffff)
                : MANUAL_LOGIN_NOTIFICATION;
        manager.notify(notificationId, builder.build());
    }
}
