package com.codex.innisfreeattendance;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.ActivityManager;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class AttendanceAccessibilityService extends AccessibilityService {
    static final String TARGET = "com.appsphere.innisfreeapp";
    private static final float LOGOUT_CONFIRM_X = 1028f / 1440f;
    private static final float LOGOUT_CONFIRM_Y = 1785f / 3120f;
    private static final long SCREEN_TIMEOUT = 24_000;
    private static final long SUBMIT_TIMEOUT = 5_000;
    private static final long LOGIN_TIMEOUT = 35_000;
    private static final int MANUAL_LOGIN_WAIT_MINUTES = 2;
    private static final long MANUAL_TIMEOUT = MANUAL_LOGIN_WAIT_MINUTES * 60_000L;
    private static final long WAKE_LOCK_TIMEOUT_PER_ACCOUNT = 10 * 60_000L + 2 * SCREEN_TIMEOUT;
    private static AttendanceAccessibilityService instance;

    private enum Step {
        OPEN_MY, SEEK_LOGOUT, CONFIRM_LOGOUT, WAIT_LOGOUT, OPEN_LOGIN,
        FILL_LOGIN, SUBMIT_LOGIN, WAIT_LOGIN, MANUAL_LOGIN, OPEN_ATTENDANCE, SEEK_ATTENDANCE,
        WAIT_ATTENDANCE, RETURN_FROM_ATTENDANCE, WAKE, FINISH
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable poll = this::process;
    private long nextRefresh;
    private long nextDialogCheck;
    private long promptStarted;
    private boolean readingDialog;
    private int generation;
    private long loginPromptRetryAt;
    private boolean reopenedLogin;
    private boolean loginFormGrace;
    private long loginNavigationAfter;
    private long deviceNoticeRetryAt;
    private boolean usedLoginCoordinate;
    private boolean usedLogoutCoordinate;
    private final AttendanceStatus.ButtonPosition logoutPosition = new AttendanceStatus.ButtonPosition(600);
    private long recentsPollUntil;
    private long recentDismissUntil;
    private final Runnable retryScheduled = this::startWhenIdle;
    private long deferralEndsAt;
    private boolean listeningForScreenOff;
    private final BroadcastReceiver screenOff = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) return;
            handler.removeCallbacks(retryScheduled);
            handler.postDelayed(retryScheduled, 150);
        }
    };
    private final List<String> results = new ArrayList<>();
    private List<LoginCredentials.Account> accounts = Collections.emptyList();
    private Step step;
    private long deadline;
    private int index;
    private int confirmed;
    private final AttendanceStatus.BannerRetry bannerRetry = new AttendanceStatus.BannerRetry();
    private boolean attendancePageSeen;
    private final AttendanceStatus.ButtonPosition attendancePosition = new AttendanceStatus.ButtonPosition(650);
    private int attendanceY;
    private int attendanceTaps;
    private long lastAttendanceTap;
    private boolean screenWasOn;
    private boolean privacy;
    private boolean targetOpened;
    private boolean signedIn;
    private boolean dismissedLoginOptions;
    private final MyNavigation.PageSettle pageSettle = new MyNavigation.PageSettle();
    private final MyNavigation.LogoutAttempt logoutAttempt = new MyNavigation.LogoutAttempt();
    private final MyNavigation.SwitchRecovery switchRecovery = new MyNavigation.SwitchRecovery();
    private long stepStarted;
    private long logoutScrollSettlesAt;
    private boolean hidLoginKeyboard;
    private boolean retriedGuestLogin;
    private boolean retriedSubmitTap;
    private long submitRetryAt;
    private long nextMyTapAt;
    private boolean triedStartupClose;
    private boolean triedOpenMyTap;
    private long unknownMySince;
    private boolean triedNoticeOptOut;
    private long nextCompletionConfirm;
    private final MyNavigation.ReturnPath returnPath = new MyNavigation.ReturnPath();
    private boolean restoreScreenOff;
    private String previousPackage;
    private View cover;
    private WindowManager windowManager;
    private PowerManager.WakeLock wakeLock;
    private boolean recentTriedDismiss;
    private boolean recentSwiped;
    private int recentSwipeAttempts;
    private long loginConfirmation;
    private boolean loginConfirmedByUser;

    static boolean isEnabled(Context context) {
        return instance != null;
    }

    static void requestManualRun(Context context) {
        if (instance == null) {
            Toast.makeText(context, "접근성 설정에서 이니스프리 자동 출석을 켜주세요.", Toast.LENGTH_LONG).show();
            return;
        }
        instance.start();
    }

    static void requestScheduledRun(Context context) {
        if (instance != null) {
            instance.deferralEndsAt = SystemClock.elapsedRealtime() + 30 * 60_000L;
            instance.startWhenIdle();
        } else {
            record(context, "접근성 서비스 연결이 필요합니다.");
        }
    }

    static void onSystemKeyguardDismissResult(boolean dismissed) {
        AttendanceAccessibilityService service = instance;
        if (service != null && service.step == Step.WAKE) service.onWake(dismissed);
    }

    static void confirmManualLogin(long confirmation) {
        AttendanceAccessibilityService service = instance;
        if (service != null && service.step == Step.MANUAL_LOGIN && confirmation != 0
                && service.loginConfirmation == confirmation) {
            service.loginConfirmedByUser = true;
            service.retry(0);
        }
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event.getPackageName() == null || !TARGET.contentEquals(event.getPackageName())
                || (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && event.getEventType() != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)) return;
        if (step != Step.OPEN_MY && step != Step.OPEN_LOGIN && step != Step.WAIT_LOGIN && step != Step.WAIT_LOGOUT
                && step != Step.CONFIRM_LOGOUT
                && step != Step.WAIT_ATTENDANCE && step != Step.RETURN_FROM_ATTENDANCE) return;

        // Coalesce events into the regular poll. Never block the event queue with WebView searches.
        String text = event.getText().toString();
        boolean prompt = text.contains("하시겠습니까") || text.contains("로그인이 필요");
        boolean result = step == Step.WAIT_ATTENDANCE && (text.contains("완료") || text.contains("이미 출석"));
        boolean returned = (step == Step.RETURN_FROM_ATTENDANCE || step == Step.WAIT_LOGIN)
                && MyNavigation.pageEvent(text);
        if (prompt || result) nextRefresh = 0;
        if (prompt && SystemClock.uptimeMillis() >= loginPromptRetryAt
                && SystemClock.uptimeMillis() < deadline) {
            boolean logout = step == Step.CONFIRM_LOGOUT && MyNavigation.isLogoutPrompt(text);
            boolean login = (step == Step.OPEN_MY || step == Step.OPEN_LOGIN || step == Step.WAIT_LOGOUT)
                    && MyNavigation.isLoginPrompt(text, false);
            if (login || logout) {
                AccessibilityNodeInfo active = getRootInActiveWindow();
                if (active != null && TARGET.contentEquals(active.getPackageName())
                        && active.getWindowId() == event.getWindowId()
                        && tapKnownConfirmation(logout ? LOGOUT_CONFIRM_X : .696f,
                                logout ? LOGOUT_CONFIRM_Y : .583f)) {
                    if (logout) advanceAfterLogoutTap();
                    else advanceAfterLoginPromptTap();
                    return;
                }
            }
        }
        if ((prompt || result || returned) && android.os.Build.VERSION.SDK_INT >= 29
                && handler.hasCallbacks(poll)) retry(0);
    }
    @Override
    public void onInterrupt() {
        if (step != null && step != Step.FINISH) finish("Android가 자동 출석을 중단했습니다.");
    }

    @Override
    public void onDestroy() {
        stopScreenOffListener();
        if (instance == this) instance = null;
        handler.removeCallbacksAndMessages(null);
        if (step != null && restoreScreenOff) performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
        closeCover();
        releaseWakeLock();
        Notifier.clearActionHint(this);
        accounts = Collections.emptyList();
        step = null;
        super.onDestroy();
    }

    private void start() {
        if (step != null) {
            Toast.makeText(this, "자동 출석이 이미 진행 중입니다.", Toast.LENGTH_SHORT).show();
            return;
        }
        handler.removeCallbacks(retryScheduled);
        stopScreenOffListener();
        Intent target = getPackageManager().getLaunchIntentForPackage(TARGET);
        if (target == null) {
            record(this, "이니스프리 앱을 먼저 설치해 주세요.");
            return;
        }
        try {
            accounts = LoginCredentials.readAccounts(this);
        } catch (Exception exception) {
            record(this, "저장된 계정을 읽을 수 없습니다.");
            return;
        }

        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        if (keyguard.isDeviceLocked() && keyguard.isDeviceSecure()) {
            accounts = Collections.emptyList();
            record(this, "휴대폰의 보안 잠금을 직접 해제한 뒤 실행해 주세요.");
            return;
        }
        PowerManager power = getSystemService(PowerManager.class);
        screenWasOn = power.isInteractive();
        restoreScreenOff = false;
        targetOpened = false;
        signedIn = accounts.isEmpty();
        dismissedLoginOptions = false;
        retriedGuestLogin = false;
        reopenedLogin = false;
        loginNavigationAfter = 0;
        loginPromptRetryAt = 0;
        usedLoginCoordinate = false;
        usedLogoutCoordinate = false;
        privacy = !screenWasOn && preferences(this).getBoolean(ScheduleManager.KEY_PRIVACY_CURTAIN, true);
        AccessibilityNodeInfo root = getRootInActiveWindow();
        previousPackage = root == null || root.getPackageName() == null ? null : root.getPackageName().toString();
        index = 0;
        switchRecovery.reset();
        confirmed = 0;
        results.clear();

        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, getPackageName() + ":attendance");
        wakeLock.acquire(WAKE_LOCK_TIMEOUT_PER_ACCOUNT * Math.max(1, accounts.size()));
        if (screenWasOn && !keyguard.isKeyguardLocked()) {
            launchTarget(target);
            return;
        }
        restoreScreenOff = !screenWasOn;
        enter(Step.WAKE, SCREEN_TIMEOUT, 6_000);
        try {
            startActivity(new Intent(this, UnlockActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        } catch (RuntimeException exception) {
            finish("화면을 깨우지 못했습니다.");
        }
    }

    private void startWhenIdle() {
        handler.removeCallbacks(retryScheduled);
        if (step != null || !preferences(this).getBoolean(ScheduleManager.KEY_ENABLED, false)) {
            stopScreenOffListener();
            return;
        }
        if (SystemClock.elapsedRealtime() >= deferralEndsAt) {
            stopScreenOffListener();
            record(this, "다른 앱을 사용 중이어서 예약 출석을 건너뛰었습니다.");
            return;
        }
        if (getSystemService(PowerManager.class).isInteractive()
                && !getSystemService(KeyguardManager.class).isKeyguardLocked()) {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            CharSequence foreground = root == null ? null : root.getPackageName();
            ComponentName home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .resolveActivity(getPackageManager());
            if (foreground == null || !(TARGET.contentEquals(foreground)
                    || getPackageName().contentEquals(foreground)
                    || home != null && home.getPackageName().contentEquals(foreground))) {
                if (!listeningForScreenOff) {
                    registerReceiver(screenOff, new IntentFilter(Intent.ACTION_SCREEN_OFF));
                    listeningForScreenOff = true;
                }
                handler.postDelayed(retryScheduled, 10_000);
                return;
            }
        }
        start();
    }

    private void stopScreenOffListener() {
        if (!listeningForScreenOff) return;
        unregisterReceiver(screenOff);
        listeningForScreenOff = false;
    }

    private void onWake(boolean dismissed) {
        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        if (!dismissed && keyguard.isKeyguardLocked()
                && !(keyguard.isDeviceLocked() && keyguard.isDeviceSecure())) {
            enter(Step.WAKE, 3_000, 2_800);
            swipe(.50f, .72f, .50f, .23f, 220);
            handler.postDelayed(() -> verifySwipeUnlock(SystemClock.uptimeMillis() + 1_900), 260);
            return;
        }
        if (!dismissed || getSystemService(KeyguardManager.class).isKeyguardLocked()) {
            finish("스와이프 잠금 화면을 열 수 없습니다.");
            return;
        }
        Intent target = getPackageManager().getLaunchIntentForPackage(TARGET);
        if (target == null) {
            finish("이니스프리 앱을 찾을 수 없습니다.");
            return;
        }
        launchTarget(target);
    }

    private void verifySwipeUnlock(long deadline) {
        if (step != Step.WAKE) return;
        if (!getSystemService(KeyguardManager.class).isKeyguardLocked()) {
            onWake(true);
        } else if (SystemClock.uptimeMillis() < deadline) {
            handler.postDelayed(() -> verifySwipeUnlock(deadline), 130);
        } else {
            finish("스와이프 잠금 화면을 열 수 없습니다.");
        }
    }

    private void launchTarget(Intent target) {
        openCover(privacy);
        if (step == Step.FINISH) return;
        try {
            startActivity(target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            targetOpened = true;
            enter(Step.OPEN_MY, SCREEN_TIMEOUT, 120);
        } catch (RuntimeException exception) {
            finish("이니스프리 앱을 열 수 없습니다.");
        }
    }

    private void enter(Step next, long timeout, long delay) {
        generation++;
        nextDialogCheck = 0;
        stepStarted = SystemClock.uptimeMillis();
        promptStarted = next == Step.CONFIRM_LOGOUT || next == Step.OPEN_LOGIN && step == Step.WAIT_LOGOUT
                ? stepStarted : -1;
        if (next == Step.CONFIRM_LOGOUT) {
            usedLogoutCoordinate = false;
        }
        if (next == Step.FILL_LOGIN || next == Step.WAIT_LOGOUT) usedLoginCoordinate = false;
        if (next == Step.SEEK_LOGOUT) {
            logoutAttempt.start(step == Step.WAIT_LOGOUT || step == Step.CONFIRM_LOGOUT);
            logoutPosition.reset();
            pageSettle.start(SystemClock.uptimeMillis());
            logoutScrollSettlesAt = 0;
            timeout = 40_000;
        }
        if (next == Step.SUBMIT_LOGIN) hidLoginKeyboard = false;
        if (next == Step.OPEN_LOGIN) {
            loginFormGrace = false;
            nextMyTapAt = SystemClock.uptimeMillis() + 480;
            timeout = LOGIN_TIMEOUT;
        }
        if (next == Step.OPEN_MY) {
            nextMyTapAt = 0;
            deviceNoticeRetryAt = 0;
            triedStartupClose = false;
            triedNoticeOptOut = false;
            triedOpenMyTap = false;
            unknownMySince = 0;
        }
        android.util.Log.d("InniStep", next.name());
        step = next;
        nextRefresh = 0;
        if (next == Step.SEEK_ATTENDANCE) {
            bannerRetry.clear();
            attendancePageSeen = false;
            attendancePosition.reset();
            attendanceY = 0;
            attendanceTaps = 0;
        }
        deadline = stepStarted + timeout;
        retry(delay);
    }

    private void retry(long delay) {
        handler.removeCallbacks(poll);
        handler.postDelayed(poll, delay);
    }

    private void process() {
        if (step == null || step == Step.FINISH) return;
        if (SystemClock.uptimeMillis() >= deadline) {
            if (step == Step.SUBMIT_LOGIN) {
                waitForHuman();
                return;
            }
            finish("시간 초과 · " + stepDescription());
            return;
        }
        if (step == Step.WAKE) {
            finish("화면을 깨우지 못했습니다.");
            return;
        }
        if (getSystemService(KeyguardManager.class).isKeyguardLocked()) {
            finish("휴대폰이 잠겨 출석을 중단했습니다.");
            return;
        }

        boolean dialog = step == Step.OPEN_MY || step == Step.OPEN_LOGIN
                || step == Step.CONFIRM_LOGOUT || step == Step.WAIT_LOGOUT;
        long now = SystemClock.uptimeMillis();
        if (Build.VERSION.SDK_INT >= 33 && now >= nextRefresh
                && (dialog || step == Step.SEEK_LOGOUT || step == Step.SEEK_ATTENDANCE
                || step == Step.WAIT_ATTENDANCE)) {
            clearCache();
            nextRefresh = now + (dialog ? 900 : 600);
        }
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || !TARGET.contentEquals(root.getPackageName())) {
            retry(step == Step.SUBMIT_LOGIN || step == Step.WAIT_LOGOUT
                    || step == Step.OPEN_LOGIN ? 120 : 500);
            return;
        }
        if (dialog && now >= loginPromptRetryAt) {
            if (Build.VERSION.SDK_INT >= 34 && step != Step.WAIT_LOGOUT
                    && !readingDialog && now >= nextDialogCheck && width() == 720 && height() == 1544) {
                checkDialog(root.getWindowId(), now);
            }
            // A whole WebView read can block the main thread longer than a screenshot is valid.
            if (DialogPixels.preferPrompt(now, promptStarted, nextDialogCheck)) {
                if (!readingDialog && fastConfirmation(root)) return;
                retry(65);
                return;
            }
            if (fastConfirmation(root)) return;
        }
        ScreenNodes screen = new ScreenNodes(root);
        if (SystemClock.uptimeMillis() - now > 500)
            android.util.Log.d("InniStep", "READ " + step + " " + (SystemClock.uptimeMillis() - now));
        if ((step == Step.SEEK_LOGOUT || step == Step.CONFIRM_LOGOUT || step == Step.WAIT_LOGOUT
                || step == Step.OPEN_LOGIN) && recoverAccountSwitch(screen, root.getWindowId())) return;
        switch (step) {
            case OPEN_MY -> openMy(screen);
            case SEEK_LOGOUT -> seekLogout(screen);
            case CONFIRM_LOGOUT -> confirmLogout(screen);
            case WAIT_LOGOUT -> waitLogout(screen);
            case OPEN_LOGIN -> openLogin(screen);
            case FILL_LOGIN -> fillLogin(screen);
            case SUBMIT_LOGIN -> submitLogin(screen);
            case WAIT_LOGIN, MANUAL_LOGIN -> waitLogin(screen);
            case OPEN_ATTENDANCE -> openAttendance(screen);
            case SEEK_ATTENDANCE, WAIT_ATTENDANCE -> attendance(screen);
            case RETURN_FROM_ATTENDANCE -> returnFromAttendance(screen);
            default -> retry(500);
        }
    }

    private boolean recoverAccountSwitch(ScreenNodes screen, int window) {
        long elapsed = SystemClock.uptimeMillis() - stepStarted;
        if (!switchRecovery.ready(elapsed) || accounts.isEmpty() || signedIn || reopenedLogin || retriedGuestLogin
                || screen.showsLoginPrompt() || showsLogoutPrompt(screen)) return false;
        AccessibilityNodeInfo active = getRootInActiveWindow();
        Intent target = getPackageManager().getLaunchIntentForPackage(TARGET);
        if (target == null || active == null || !TARGET.contentEquals(active.getPackageName())
                || active.getWindowId() != window || getSystemService(KeyguardManager.class).isKeyguardLocked()) {
            retry(250);
            return true;
        }
        if (!switchRecovery.take(elapsed, screen.byId("loginid") != null || screen.byId("loginpassword") != null,
                screen.requiresLoginIntervention())) return false;
        // Restart only the shop's screen. Keep the pending account and all confirmed results.
        android.util.Log.d("InniStep", "RECOVER " + step);
        usedLoginCoordinate = false;
        loginNavigationAfter = loginPromptRetryAt = 0;
        launchTarget(target.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK));
        return true;
    }

    private void openMy(ScreenNodes screen) {
        if (dismissDeviceNotice(screen)) return;
        if (acceptLoginPrompt(screen)) return;
        if (screen.byId("loginid") != null && screen.byId("loginpassword") != null) {
            if (accounts.isEmpty()) waitForHuman();
            else enter(Step.FILL_LOGIN, SCREEN_TIMEOUT, 0);
            return;
        }

        boolean onMyPage = screen.hasMyPageHeading(height());
        if (!onMyPage || screen.loginEntry() != null) unknownMySince = 0;
        else if (unknownMySince == 0) unknownMySince = SystemClock.uptimeMillis();
        if (!onMyPage && screen.startupNoticeOption() != null && dismissStartupNotice(screen)) {
            retry(130);
            return;
        }
        if (!onMyPage && !triedOpenMyTap
                && tapMyFromStartup(screen)) {
            triedOpenMyTap = true;
            retry(180);
            return;
        }
        // The account already present at startup is not one we have verified for this run.
        if (!signedIn && MyNavigation.startupAccountKnown(screen.logoutButton(width(), height()) != null,
                onMyPage && screen.contains("멤버시네요"), onMyPage && screen.showsAlreadyCheckedLabel())) {
            enter(Step.SEEK_LOGOUT, SCREEN_TIMEOUT, 0);
            return;
        }
        if (onMyPage && screen.showsAlreadyCheckedLabel()) {
            if (signedIn) {
                accountComplete(AttendanceStatus.Result.ALREADY, true);
            } else {
                enter(Step.SEEK_LOGOUT, SCREEN_TIMEOUT, 0);
            }
            return;
        }
        if (screen.exact("출석체크 완료", "이미 출석체크 하셨습니다.") != null
                || screen.showsAlreadyCheckedLabel() && screen.exact("확인") != null) {
            click(screen.exact("확인"));
        } else if (screen.exact("이벤트") != null
                && (screen.contains("나의 출석일수") || screen.showsAlreadyCheckedLabel())) {
            performGlobalAction(GLOBAL_ACTION_BACK);
        } else if (screen.attendanceBanner() != null) {
            enter(signedIn ? Step.OPEN_ATTENDANCE : Step.SEEK_LOGOUT, SCREEN_TIMEOUT, 0);
            return;
        } else if (signedIn && (screen.logoutButton(width(), height()) != null
                || onMyPage && screen.loginEntry() == null)
                || MyNavigation.inspectUnknownAccount(unknownMySince, SystemClock.uptimeMillis())) {
            enter(signedIn ? Step.OPEN_ATTENDANCE : Step.SEEK_LOGOUT, SCREEN_TIMEOUT, 0);
            return;
        } else if ((onMyPage || triedOpenMyTap) && click(screen.loginEntry())) {
            enter(Step.OPEN_LOGIN, SCREEN_TIMEOUT, 60);
            return;
        } else if (!onMyPage) {
            if (!triedOpenMyTap && tapMyFromStartup(screen)) {
                triedOpenMyTap = true;
            } else if (!triedStartupClose && dismissStartupNotice(screen)) {
                triedStartupClose = true;
                if (screen.startupNoticeOption() != null) triedStartupClose = false;
            } else {
                tapMyFromStartup(screen);
            }
        }
        retry(150);
    }

    private boolean dismissDeviceNotice(ScreenNodes screen) {
        return tapDeviceNoticeOption(screen.deviceNoticeOptOut());
    }

    private boolean tapDeviceNoticeOption(AccessibilityNodeInfo option) {
        if (option == null || !option.isVisibleToUser() || !option.isEnabled()) return false;
        long now = SystemClock.uptimeMillis();
        if (now < deviceNoticeRetryAt) {
            retry(deviceNoticeRetryAt - now);
            return true;
        }
        Rect box = ScreenNodes.bounds(option);
        if (box.isEmpty()) return false;
        float x = width() * (311f / 1440f);
        float y = height() * (1013f / 3120f);
        if (!box.contains((int) x, (int) y)) {
            x = box.centerX();
            y = box.centerY();
        }
        if (!gesture(x, y, x, y, 24)) return false;
        deviceNoticeRetryAt = now + 180;
        retry(65);
        return true;
    }

    // The shop may draw its dialog seconds before exposing the text to accessibility.
    @android.annotation.TargetApi(34)
    private void checkDialog(int window, long started) {
        int request = generation;
        boolean logout = step == Step.CONFIRM_LOGOUT;
        readingDialog = true;
        nextDialogCheck = started + 225;
        try {
            takeScreenshotOfWindow(window, getMainExecutor(), new TakeScreenshotCallback() {
                @Override public void onFailure(int errorCode) {
                    readingDialog = false;
                    nextDialogCheck = SystemClock.uptimeMillis() + 1200;
                }

                @Override public void onSuccess(ScreenshotResult result) {
                    readingDialog = false;
                    try (android.hardware.HardwareBuffer buffer = result.getHardwareBuffer()) {
                        if (request != generation || step == null || step == Step.FINISH
                                || buffer.getWidth() != 720 || buffer.getHeight() != 1544) return;
                        Bitmap hardware = Bitmap.wrapHardwareBuffer(buffer, result.getColorSpace());
                        if (hardware == null) return;
                        try {
                            Bitmap pixels = hardware.copy(Bitmap.Config.ARGB_8888, false);
                            if (pixels == null) return;
                            try {
                                if (!DialogPixels.matches(pixels::getPixel, logout)) return;
                            } finally {
                                pixels.recycle();
                            }
                        } finally {
                            hardware.recycle();
                        }
                    } catch (IllegalArgumentException | IllegalStateException unavailable) {
                        return;
                    }
                    AccessibilityNodeInfo active = getRootInActiveWindow();
                    long now = SystemClock.uptimeMillis();
                    if (now - started > 600 || now >= deadline || now < loginPromptRetryAt
                            || active == null || active.getWindowId() != window
                            || !TARGET.contentEquals(active.getPackageName())
                            || getSystemService(KeyguardManager.class).isKeyguardLocked()) return;
                    int y = DialogPixels.center(logout);
                    if (!gesture(511, y, 511, y, 30)) return;
                    android.util.Log.d("InniStep", "DIALOG " + step + " " + (now - started) + "ms");
                    if (logout) advanceAfterLogoutTap();
                    else advanceAfterLoginPromptTap();
                }
            });
        } catch (SecurityException | IllegalStateException unavailable) {
            readingDialog = false;
            nextDialogCheck = deadline;
        }
    }

    // Search the active window before traversing the entire shopping WebView.
    private boolean fastConfirmation(AccessibilityNodeInfo root) {
        boolean logout = step == Step.CONFIRM_LOGOUT;
        for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText("하시겠습니까")) {
            if (!node.isVisibleToUser() || !TARGET.contentEquals(node.getPackageName())
                    || node.getWindowId() != root.getWindowId()) continue;
            String message = node.getText() + " " + node.getContentDescription();
            if (logout ? !MyNavigation.isLogoutPrompt(message)
                    : !MyNavigation.isLoginPrompt(message, true)) continue;
            for (AccessibilityNodeInfo button : root.findAccessibilityNodeInfosByText("확인")) {
                if (!button.isVisibleToUser()
                        || !TARGET.contentEquals(button.getPackageName())
                        || !("확인".contentEquals(String.valueOf(button.getText()))
                        || "확인".contentEquals(String.valueOf(button.getContentDescription())))) continue;
                Rect box = ScreenNodes.bounds(button);
                int x = box.centerX(), y = box.centerY();
                if (!MyNavigation.confirmButton(button.getWindowId() == root.getWindowId(),
                        button.isEnabled(), x, y, width(), height())) continue;
                if (!gesture(x, y, x, y, 24)) return false;
                android.util.Log.d("InniStep", logout ? "FAST_LOGOUT" : "FAST_LOGIN");
                if (logout) advanceAfterLogoutTap();
                else advanceAfterLoginPromptTap();
                return true;
            }
        }
        return false;
    }

    private boolean acceptLoginPrompt(ScreenNodes screen) {
        if (!screen.showsLoginPrompt()) return false;
        long now = SystemClock.uptimeMillis();
        if (now < loginPromptRetryAt) {
            retry(loginPromptRetryAt - now);
            return true;
        }
        return tapLoginConfirmation(screen);
    }

    private boolean tapLoginConfirmation(ScreenNodes screen) {
        AccessibilityNodeInfo confirm = screen.exact("확인");
        boolean accepted;
        if (confirm == null) {
            accepted = tapKnownConfirmation(.696f, .583f);
        } else {
            Rect box = ScreenNodes.bounds(confirm);
            boolean rightButton = confirm.isEnabled() && TARGET.contentEquals(confirm.getPackageName())
                    && box.centerX() > width() * .55f && box.centerX() < width()
                    && box.centerY() > height() * .44f && box.centerY() < height() * .71f;
            accepted = (rightButton && gesture(box.centerX(), box.centerY(), box.centerX(), box.centerY(), 40))
                    || click(confirm);
        }
        if (accepted) {
            advanceAfterLoginPromptTap();
        } else {
            retry(150);
        }
        return true;
    }

    private void advanceAfterLoginPromptTap() {
        android.util.Log.d("InniStep", "LOGIN_CONFIRM");
        loginPromptRetryAt = SystemClock.uptimeMillis() + 320;
        loginNavigationAfter = SystemClock.uptimeMillis() + 1200;
        if (step != Step.OPEN_LOGIN) enter(Step.OPEN_LOGIN, SCREEN_TIMEOUT, 50);
        else {
            if (!loginFormGrace) {
                deadline = Math.max(deadline, SystemClock.uptimeMillis() + 15_000);
                loginFormGrace = true;
            }
            retry(65);
        }
        promptStarted = -1;
    }

    private boolean tapKnownConfirmation(float x, float y) {
        boolean logout = x == LOGOUT_CONFIRM_X;
        if (logout ? usedLogoutCoordinate : usedLoginCoordinate) return false;
        int w = width();
        int h = height();
        if (w <= 0 || h < w * 2.05f || h > w * 2.28f) return false;
        if (!gesture(w * x, h * y, w * x, h * y, logout ? 24 : 40)) return false;
        if (logout) usedLogoutCoordinate = true;
        else usedLoginCoordinate = true;
        return true;
    }

    private boolean dismissStartupNotice(ScreenNodes screen) {
        AccessibilityNodeInfo option = screen.startupNoticeOption();
        if (option == null) {
            triedNoticeOptOut = false;
        } else if (!triedNoticeOptOut) {
            triedNoticeOptOut = true;
            CharSequence label = option.getText();
            if (!option.isChecked() && (label == null || screen.checkedOption(label.toString()) == null)
                    && click(option)) return true;
        }
        return click(screen.startupClose(width(), height()));
    }

    private boolean tapConfirmation(ScreenNodes screen, float x, float y) {
        if (tapKnownConfirmation(x, y)) return true;
        int w = width();
        int h = height();
        AccessibilityNodeInfo button = screen.exact("확인");
        if (button != null) {
            Rect box = ScreenNodes.bounds(button);
            if (button.isEnabled() && box.centerX() > w * .55f
                    && box.centerY() > h * .44f && box.centerY() < h * .71f) {
                return gesture(box.centerX(), box.centerY(), box.centerX(), box.centerY(), 45);
            }
        }
        return click(button);
    }

    private boolean tapMyTab(ScreenNodes screen) {
        int screenWidth = width();
        int screenHeight = height();
        AccessibilityNodeInfo tab = screen.myTab(screenWidth, screenHeight);
        AccessibilityNodeInfo home = screen.homeTab(screenWidth, screenHeight);
        if (tab != null && !triedOpenMyTap && step == Step.OPEN_MY && click(tab)) return true;
        if ((home != null || tab != null) && screenHeight >= screenWidth * 2.05f
                && screenHeight <= screenWidth * 2.28f) {
            float x = screenWidth * (1297f / 1440f);
            float y = screenHeight * (2850f / 3120f);
            if (tab == null || ScreenNodes.bounds(tab).contains((int) x, (int) y)) {
                return gesture(x, y, x, y, 55);
            }
        }
        if (tab != null) {
            Rect box = ScreenNodes.bounds(tab);
            return gesture(box.centerX(), box.centerY(), box.centerX(), box.centerY(), 65);
        }
        if (home == null) return false;
        float x = screenWidth * .90f;
        int y = ScreenNodes.bounds(home).centerY();
        return gesture(x, y, x, y, 65);
    }

    private boolean tapMyFromStartup(ScreenNodes screen) {
        long now = SystemClock.uptimeMillis();
        if (now < nextMyTapAt || !tapMyTab(screen)) return false;
        nextMyTapAt = now + 550;
        return true;
    }

    private void seekLogout(ScreenNodes screen) {
        long now = SystemClock.uptimeMillis();
        if (now < logoutScrollSettlesAt) {
            retry(logoutScrollSettlesAt - now);
            return;
        }
        if (acceptLoginPrompt(screen)) return;
        if (showsLogoutPrompt(screen)) {
            enter(Step.CONFIRM_LOGOUT, SCREEN_TIMEOUT, 0);
            return;
        }
        if (screen.byId("loginid") != null && screen.byId("loginpassword") != null) {
            enter(Step.OPEN_LOGIN, SCREEN_TIMEOUT, 0);
            return;
        }
        AccessibilityNodeInfo logout = screen.logoutButton(width(), height());
        if (logout == null && screen.exact("로그인 / 회원가입", "로그인/회원가입") != null
                && !screen.showsAlreadyCheckedLabel() && !screen.contains("멤버시네요")) {
            enter(Step.OPEN_LOGIN, SCREEN_TIMEOUT, 0);
            return;
        }
        if (logout == null) logoutPosition.reset();
        if (screen.exact("확인", "취소") != null) {
            retry(100);
            return;
        }
        if (logout != null && stableLogout(logout, now) && tapLogoutControl(screen, logout)) {
            enter(Step.CONFIRM_LOGOUT, SCREEN_TIMEOUT, 55);
            return;
        }
        if (logout == null && screen.hasMyPageHeading(height()) && !screen.contains("멤버시네요")
                && !screen.showsAlreadyCheckedLabel()
                && screen.attendanceBanner() == null
                && click(screen.loginEntry())) {
            enter(Step.OPEN_LOGIN, SCREEN_TIMEOUT, 270);
            return;
        }
        AccessibilityNodeInfo order = screen.exact("주문내역", "주문 내역");
        if (logoutAttempt.shouldScroll(screen.hasMyPageHeading(height()),
                logout == null ? 0 : ScreenNodes.bounds(logout).centerY(), height(), order != null, now)) {
            if (!pageSettle.ready(order == null ? 0 : ScreenNodes.bounds(order).centerY(), now)) {
                retry(120);
                return;
            }
            float x = width() * .42f;
            if (gesture(x, height() * .76f, x, height() * .15f, 155)) {
                logoutAttempt.scrolled(SystemClock.uptimeMillis());
                logoutPosition.reset();
                logoutScrollSettlesAt = SystemClock.uptimeMillis() + 550;
                android.util.Log.d("InniStep", "LOGOUT_SCROLL");
                retry(550);
                return;
            }
        }
        retry(100);
    }

    private boolean showsLogoutPrompt(ScreenNodes screen) {
        return screen.contains("로그아웃 하시겠습니까", "로그아웃하시겠습니까", "로그 아웃 하시겠습니까");
    }

    private boolean stableLogout(AccessibilityNodeInfo logout, long now) {
        Rect box = ScreenNodes.bounds(logout);
        return logoutPosition.stable(box.centerX(), box.centerY(), now);
    }

    private boolean tapLogoutControl(ScreenNodes screen, AccessibilityNodeInfo logout) {
        Rect button = ScreenNodes.bounds(logout);
        if (!logout.refresh() || !logout.isVisibleToUser() || !logout.isEnabled()
                || !TARGET.contentEquals(logout.getPackageName())
                || !ScreenNodes.isLogoutLabel(logout.getText())
                && !ScreenNodes.isLogoutLabel(logout.getContentDescription())
                || !button.equals(ScreenNodes.bounds(logout))) return false;
        AccessibilityNodeInfo employee = screen.exact("임직원서비스", "임직원 서비스");
        int x = button.centerX(), y = button.centerY();
        if (MyNavigation.measuredFooter(x, y, width(), height())) {
            x = 518;
            y = 626;
        }
        if (!MyNavigation.logoutTarget(x, y, width(), height(),
                employee == null ? 0 : ScreenNodes.bounds(employee).centerY())) return false;
        android.util.Log.d("InniStep", "LOGOUT_TAP " + x + "," + y);
        return gesture(x, y, x, y, 55);
    }

    private void confirmLogout(ScreenNodes screen) {
        if (showsLogoutPrompt(screen)) {
            if (tapConfirmation(screen, LOGOUT_CONFIRM_X, LOGOUT_CONFIRM_Y)) {
                advanceAfterLogoutTap();
                return;
            }
        } else {
            if (acceptLoginPrompt(screen)) return;
            boolean logoutVisible = screen.logoutButton(width(), height()) != null;
            if (retryStalledLogout(screen, logoutVisible)) return;
            if (!logoutVisible && (screen.byId("loginid") != null || screen.loginEntry() != null
                    && screen.attendanceBanner() == null)) {
                enter(Step.OPEN_LOGIN, SCREEN_TIMEOUT, 0);
                return;
            } else if (!logoutVisible
                    && !screen.hasMyPageHeading(height()) && screen.homeTab(width(), height()) != null) {
                enter(Step.WAIT_LOGOUT, SCREEN_TIMEOUT, 0);
                return;
            }
        }
        retry(60);
    }

    private void advanceAfterLogoutTap() {
        loginPromptRetryAt = SystemClock.uptimeMillis() + 280;
        enter(Step.WAIT_LOGOUT, SCREEN_TIMEOUT, 95);
    }

    private boolean retryStalledLogout(ScreenNodes screen, boolean stillSignedIn) {
        long elapsed = SystemClock.uptimeMillis() - stepStarted;
        if (!logoutAttempt.retryLogout(elapsed, stillSignedIn)
                || screen.exact("확인", "취소") != null) return false;
        android.util.Log.d("InniStep", "RETRY " + step);
        enter(Step.SEEK_LOGOUT, SCREEN_TIMEOUT, 0);
        return true;
    }

    private void waitLogout(ScreenNodes screen) {
        if (acceptLoginPrompt(screen)) return;
        if (showsLogoutPrompt(screen)) {
            if (SystemClock.uptimeMillis() >= loginPromptRetryAt) {
                loginPromptRetryAt = SystemClock.uptimeMillis() + 300;
                tapConfirmation(screen, LOGOUT_CONFIRM_X, LOGOUT_CONFIRM_Y);
            }
            retry(65);
            return;
        }
        boolean logoutVisible = screen.logoutButton(width(), height()) != null;
        boolean stillSignedIn = logoutVisible || screen.showsAlreadyCheckedLabel()
                || screen.attendanceBanner() != null;
        if (retryStalledLogout(screen, stillSignedIn)) return;
        if (!stillSignedIn
                && !screen.contains("로그아웃 하시겠습니까", "로그아웃하시겠습니까", "로그 아웃 하시겠습니까")
                && screen.attendanceBanner() == null) {
            if (screen.byId("loginid") != null || screen.loginEntry() != null) {
                enter(Step.OPEN_LOGIN, SCREEN_TIMEOUT, 0);
                return;
            }
            if (tapMyTab(screen)) {
                enter(Step.OPEN_LOGIN, SCREEN_TIMEOUT, 140);
                return;
            }
        }
        retry(65);
    }

    private void openLogin(ScreenNodes screen) {
        if (screen.requiresLoginIntervention()) {
            waitForHuman();
            return;
        }
        if (dismissDeviceNotice(screen)) return;
        if (acceptLoginPrompt(screen)) return;
        if (screen.byId("loginid") != null && screen.byId("loginpassword") != null) {
            if (accounts.isEmpty()) waitForHuman();
            else enter(Step.FILL_LOGIN, SCREEN_TIMEOUT, 0);
            return;
        }
        if (!screen.hasMyPageHeading(height()) && dismissStartupNotice(screen)) {
            retry(100);
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (now < loginNavigationAfter || screen.byId("loginid") != null || screen.byId("loginpassword") != null) {
            retry(70);
            return;
        }
        boolean opened = click(screen.loginEntry());
        if (opened) loginNavigationAfter = now + 1200;
        if (!opened && SystemClock.uptimeMillis() >= nextMyTapAt
                && !screen.hasMyPageHeading(height()) && tapMyTab(screen)) {
            nextMyTapAt = SystemClock.uptimeMillis() + 480;
        }
        retry(opened ? 100 : 65);
    }

    private void fillLogin(ScreenNodes screen) {
        AccessibilityNodeInfo username = screen.byId("loginid");
        AccessibilityNodeInfo password = screen.byId("loginpassword");
        if (username == null || password == null || !username.isEditable() || !password.isEditable()
                || !password.isPassword()
                || !TARGET.contentEquals(username.getPackageName())
                || !TARGET.contentEquals(password.getPackageName())) {
            if (MyNavigation.reopenLogin(SystemClock.uptimeMillis() - (deadline - SCREEN_TIMEOUT),
                    reopenedLogin, username != null, password != null)) {
                reopenedLogin = true;
                dismissedLoginOptions = false;
                enter(Step.OPEN_LOGIN, SCREEN_TIMEOUT, 0);
                return;
            }
            retry(120);
            return;
        }
        if (!dismissedLoginOptions && index + 1 < accounts.size()) {
            for (String option : Arrays.asList("자동로그인", "아이디 저장")) {
                AccessibilityNodeInfo checked = screen.checkedOption(option);
                if (checked != null && click(checked)) {
                    retry(160);
                    return;
                }
            }
            dismissedLoginOptions = true;
        }
        LoginCredentials.Account account = accounts.get(index);
        if (!ScreenNodes.setText(username, account.username) || !ScreenNodes.setText(password, account.password)) {
            waitForHuman();
            return;
        }
        retriedSubmitTap = false;
        enter(Step.SUBMIT_LOGIN, SUBMIT_TIMEOUT, 60);
    }

    private void submitLogin(ScreenNodes screen) {
        AccessibilityNodeInfo password = screen.byId("loginpassword");
        AccessibilityNodeInfo username = screen.byId("loginid");
        if (screen.requiresLoginIntervention()) {
            waitForHuman();
            return;
        }
        // No submit gesture has been dispatched yet. Recover only a lost form.
        if (MyNavigation.reopenLogin(SystemClock.uptimeMillis() - (deadline - SUBMIT_TIMEOUT),
                reopenedLogin, username != null, password != null)) {
            reopenedLogin = true;
            dismissedLoginOptions = false;
            android.util.Log.d("InniStep", "RESTORE_FORM");
            enter(Step.OPEN_LOGIN, SCREEN_TIMEOUT, 0);
            return;
        }
        if (username != null && password != null && password.isPassword()) {
            AccessibilityNodeInfo button = screen.loginButton(password);
            for (android.view.accessibility.AccessibilityWindowInfo window : getWindows()) {
                if (window.getType() == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                    Rect keyboard = new Rect();
                    window.getBoundsInScreen(keyboard);
                    if (button == null || Rect.intersects(keyboard, ScreenNodes.bounds(button))) {
                        if (!hidLoginKeyboard) {
                            hidLoginKeyboard = performGlobalAction(GLOBAL_ACTION_BACK);
                        }
                        retry(160);
                        return;
                    }
                }
            }
            if (button != null && button.isEnabled()) {
                Rect bounds = ScreenNodes.bounds(button);
                GestureResultCallback submission = new GestureResultCallback() {
                    @Override
                    public void onCompleted(GestureDescription gesture) {
                        if (step == Step.SUBMIT_LOGIN) {
                            submitRetryAt = SystemClock.uptimeMillis() + 1_800;
                            enter(Step.WAIT_LOGIN, LOGIN_TIMEOUT, 85);
                        }
                    }

                    @Override
                    public void onCancelled(GestureDescription gesture) {
                        if (step == Step.SUBMIT_LOGIN) retry(120);
                    }
                };
                if (gesture(bounds.centerX(), bounds.centerY(), bounds.centerX(), bounds.centerY(),
                        65, submission)) return;
            }
        }
        retry(120);
    }

    private void waitForHuman() {
        if (step == Step.MANUAL_LOGIN) return;
        openCover(false);
        loginConfirmation = 0;
        loginConfirmedByUser = false;
        Notifier.vibrateVerification(this);
        Notifier.showActionHint(this, "이니스프리 앱에서 " + accountLabel()
                + "으로 로그인을 마쳐주세요. 최대 " + MANUAL_LOGIN_WAIT_MINUTES + "분 기다립니다.");
        enter(Step.MANUAL_LOGIN, MANUAL_TIMEOUT, 650);
    }

    private void waitLogin(ScreenNodes screen) {
        AccessibilityNodeInfo userField = screen.byId("loginid");
        AccessibilityNodeInfo passwordField = screen.byId("loginpassword");
        boolean formVisible = userField != null && passwordField != null
                && userField.isEditable() && passwordField.isEditable()
                && screen.loginButton(passwordField) != null;
        boolean attendancePage = screen.exact("이벤트") != null && screen.contains("나의 출석일수");
        boolean loggedIn = !formVisible && (screen.showsAlreadyCheckedLabel() || attendancePage
                || screen.attendanceBanner() != null
                || screen.hasMyPageHeading(height()) && screen.contains("멤버시네요")
                || screen.logoutButton(width(), height()) != null);
        if (!loggedIn && screen.requiresLoginIntervention()) {
            waitForHuman();
            retry(500);
            return;
        }
        if (loggedIn) {
            if (step == Step.MANUAL_LOGIN && !accounts.isEmpty() && !loginConfirmedByUser) {
                if (loginConfirmation == 0) {
                    if (!Notifier.canShowConfirmation(this)) {
                        finish("계정 확인에 필요한 결과 알림이 꺼져 있습니다. 알림을 허용하고 다시 실행해 주세요.");
                        return;
                    }
                    loginConfirmation = SystemClock.elapsedRealtimeNanos();
                    Notifier.confirmAccount(this, accountLabel(), loginConfirmation);
                }
                retry(750);
                return;
            }
            Notifier.clearActionHint(this);
            signedIn = true;
            openCover(privacy);
            if (step == Step.FINISH) return;
            enter(Step.OPEN_ATTENDANCE, SCREEN_TIMEOUT, 0);
            return;
        }
        if (userField != null || passwordField != null) {
            if (step == Step.WAIT_LOGIN && formVisible && !retriedSubmitTap
                    && SystemClock.uptimeMillis() >= submitRetryAt) {
                AccessibilityNodeInfo button = screen.loginButton(passwordField);
                if (button != null && button.isEnabled()) {
                    retriedSubmitTap = true;
                    click(button);
                }
            }
            retry(100);
            return;
        }
        if (!screen.hasMyPageHeading(height())) {
            if (screen.showsLoginPrompt()) {
                if (step == Step.WAIT_LOGIN && !retriedGuestLogin) {
                    retriedGuestLogin = true;
                    dismissedLoginOptions = false;
                    acceptLoginPrompt(screen);
                    return;
                }
                finish("로그인 제출 후에도 이니스프리가 로그인이 필요하다고 표시했습니다.");
                return;
            }
            if (dismissStartupNotice(screen)) {
                retry(100);
                return;
            }
            tapMyTab(screen);
        }
        retry(110);
    }

    private void openAttendance(ScreenNodes screen) {
        if (acceptLoginPrompt(screen)) return;
        if (screen.showsAlreadyCheckedLabel()) {
            click(screen.exact("확인"));
            accountComplete(AttendanceStatus.Result.ALREADY, screen.hasMyPageHeading(height()));
            return;
        }
        if (screen.contains("나의 출석일수") && screen.exact("이벤트") != null) {
            enter(Step.SEEK_ATTENDANCE, SCREEN_TIMEOUT, 0);
            return;
        }
        if (click(screen.attendanceBanner())) {
            enter(Step.SEEK_ATTENDANCE, SCREEN_TIMEOUT, 0);
            bannerRetry.start(SystemClock.uptimeMillis());
            return;
        }
        if (screen.byId("loginid") != null) {
            waitForHuman();
            return;
        }
        if (screen.hasMyPageHeading(height()) && click(screen.loginEntry())) {
            enter(Step.OPEN_LOGIN, SCREEN_TIMEOUT, 270);
            return;
        }
        if (screen.hasMyPageHeading(height())) {
            if (screen.logoutButton(width(), height()) == null && !screen.scrollDown()) {
                swipe(.51f, .72f, .51f, .29f, 260);
            }
            retry(400);
            return;
        }
        swipe(.51f, .27f, .51f, .86f, 380);
        retry(650);
    }

    private boolean completeAttendance(ScreenNodes screen, boolean submitted) {
        boolean completionDialog = screen.exact("출석체크 완료", "출석 체크 완료") != null;
        boolean completeButton = attendancePageSeen && screen.exact("출석완료", "출석 완료") != null;
        boolean already = screen.showsAlreadyCheckedLabel()
                || screen.contains("이미 출석체크", "이미 출석 체크", "이미 출석하셨");
        AttendanceStatus.Result result = AttendanceStatus.confirmed(
                submitted, completionDialog, completeButton, already);
        if (result != null) {
            if (completionDialog || already) click(screen.exact("확인"));
            accountComplete(result, screen.hasMyPageHeading(height()));
            return true;
        }
        return false;
    }

    private void attendance(ScreenNodes screen) {
        if (screen.byId("loginid") != null) {
            waitForHuman();
            return;
        }
        boolean hasDays = screen.contains("나의 출석일수");
        AccessibilityNodeInfo banner = bannerRetry.pending() && !hasDays ? screen.attendanceBanner() : null;
        attendancePageSeen = banner == null && (hasDays || screen.exact("이벤트") != null
                || attendancePageSeen && !screen.hasMyPageHeading(height()));
        if (attendancePageSeen) bannerRetry.clear();
        boolean submitted = step == Step.WAIT_ATTENDANCE;
        if (completeAttendance(screen, submitted)) return;
        // A WebView can accept ACTION_CLICK without following the banner link.
        if (banner != null) {
            Rect box = ScreenNodes.bounds(banner);
            if (TARGET.contentEquals(banner.getPackageName()) && screen.exact("확인", "취소") == null
                    && box.centerX() > 0 && box.centerX() < width()
                    && AttendanceStatus.canClickControl(box.centerY(), box.height(), height())
                    && bannerRetry.take(SystemClock.uptimeMillis())) {
                gesture(box.centerX(), box.centerY(), box.centerX(), box.centerY(), 65);
            }
            retry(180);
            return;
        }
        boolean canInteract = attendancePageSeen && screen.exact("확인", "취소") == null;
        if (canInteract && tryAttendanceTap(screen)) return;
        attendancePosition.reset();
        attendanceY = 0;
        if (!submitted && canInteract) {
            swipe(.51f, .73f, .51f, .49f, AttendanceStatus.SCROLL_MS);
            retry(AttendanceStatus.SCROLL_WAIT_MS);
            return;
        }
        retry(submitted ? 50 : 60);
    }

    private boolean tryAttendanceTap(ScreenNodes screen) {
        DisplayMetrics display = metrics();
        ScreenNodes.AttendanceControl control = screen.attendanceControl(
                TARGET, display.widthPixels, display.heightPixels);
        if (control == null) return false;
        Rect box = control.bounds();
        long now = SystemClock.uptimeMillis();
        if (control.action() == null && !AttendanceStatus.canTap(
                box.centerY(), box.height(), display.heightPixels)) return false;
        boolean stable = attendancePosition.stable(box.centerX(), box.centerY(), now);
        boolean ready = AttendanceStatus.readyToTap(attendanceY, box.centerY(),
                display.heightPixels, attendanceTaps, now - lastAttendanceTap);
        attendanceY = box.centerY();
        if (stable && ready) {
            boolean canTap = AttendanceStatus.canTap(attendanceY, box.height(), display.heightPixels);
            boolean action = (!canTap || attendanceTaps == 1) && control.action() != null
                    && control.action().performAction(AccessibilityNodeInfo.ACTION_CLICK);
            if (!action && (!canTap || !gesture(box.centerX(), attendanceY, box.centerX(), attendanceY, 90,
                    new GestureResultCallback() {
                        @Override public void onCompleted(GestureDescription g) {
                            android.util.Log.d("InniStep", "TOUCH_DELIVERED");
                        }
                        @Override public void onCancelled(GestureDescription g) {
                            android.util.Log.d("InniStep", "TOUCH_CANCELLED");
                        }
                    }))) {
                retry(150);
                return true;
            }
            android.util.Log.d("InniStep", (action ? "ATTENDANCE_ACTION " : "ATTENDANCE_TAP ") + box.centerX() + "," + attendanceY);
            lastAttendanceTap = now;
            if (++attendanceTaps == 1) {
                enter(Step.WAIT_ATTENDANCE, 45_000, 200);
                return true;
            }
        }
        retry(50);
        return true;
    }

    private void accountComplete(AttendanceStatus.Result result, boolean onMyPage) {
        results.add(accountLabel() + " " + result.label);
        if (result.verified) confirmed++;
        if (accounts.isEmpty() || ++index >= accounts.size()) {
            handler.postDelayed(() -> finish(null), 150);
            return;
        }
        signedIn = false;
        switchRecovery.reset();
        dismissedLoginOptions = false;
        retriedGuestLogin = false;
        reopenedLogin = false;
        loginNavigationAfter = 0;
        returnPath.reset();
        nextCompletionConfirm = SystemClock.uptimeMillis() + 350;
        enter(onMyPage ? Step.SEEK_LOGOUT : Step.RETURN_FROM_ATTENDANCE, SCREEN_TIMEOUT,
                onMyPage ? 0 : 70);
    }

    private void returnFromAttendance(ScreenNodes screen) {
        AccessibilityNodeInfo confirm = screen.exact("확인");
        if (confirm != null && (screen.exact("출석체크 완료", "출석 체크 완료") != null
                || screen.contains("이미 출석체크", "이미 출석 체크", "이미 출석하셨")
                || screen.showsAlreadyCheckedLabel())) {
            long time = SystemClock.uptimeMillis();
            if (time >= nextCompletionConfirm) {
                click(confirm);
                nextCompletionConfirm = time + 450;
            }
            retry(85);
            return;
        }
        boolean myPage = screen.hasMyPageHeading(height()) || screen.logoutButton(width(), height()) != null;
        boolean tabsOnly = !myPage && screen.exact("이벤트") == null && !screen.contains("나의 출석일수")
                && (screen.myTab(width(), height()) != null || screen.homeTab(width(), height()) != null);
        long now = SystemClock.uptimeMillis();
        switch (returnPath.next(now, myPage, tabsOnly)) {
            case LOGOUT -> {
                enter(Step.SEEK_LOGOUT, SCREEN_TIMEOUT, 0);
                return;
            }
            case BACK -> {
                returnPath.sendBack(now, () -> click(screen.exact("뒤로가기", "뒤로 가기", "뒤로")),
                        () -> performGlobalAction(GLOBAL_ACTION_BACK));
            }
            case MY_TAB -> {
                // Stay in this step so a stale event page cannot trigger OPEN_MY's Back action.
                if (tapMyTab(screen)) returnPath.myTapped();
            }
            case WAIT -> { }
        }
        retry(100);
    }

    private String accountLabel() {
        return accounts.isEmpty() ? "현재 계정" : (index + 1) + "번 계정";
    }

    private String stepDescription() {
        return switch (step) {
            case OPEN_MY -> "마이페이지 열기";
            case SEEK_LOGOUT -> "이전 계정 로그아웃 버튼 찾기";
            case CONFIRM_LOGOUT -> "이전 계정 로그아웃 확인창";
            case WAIT_LOGOUT -> "이전 계정 로그아웃 후 화면 전환";
            case OPEN_LOGIN -> "로그인 화면 열기";
            case FILL_LOGIN -> "로그인 정보 입력";
            case SUBMIT_LOGIN -> "로그인 버튼 누르기";
            case WAIT_LOGIN -> "로그인 응답 확인";
            case MANUAL_LOGIN -> "직접 로그인 대기";
            case OPEN_ATTENDANCE, SEEK_ATTENDANCE -> "출석 이벤트 찾기";
            case WAIT_ATTENDANCE -> "서버 출석 결과 확인";
            case RETURN_FROM_ATTENDANCE -> "출석 후 마이페이지 복귀";
            case WAKE -> "화면 켜기";
            case FINISH -> "최근 앱 정리";
        };
    }

    private void finish(String interruption) {
        if (step == null || step == Step.FINISH) return;
        handler.removeCallbacksAndMessages(null);
        if (interruption != null) results.add(accountLabel() + " · " + interruption);
        int total = Math.max(1, accounts.size());
        android.util.Log.d("InniStep", interruption == null ? "DONE" : "STOP " + step);
        String summary = "출석 확인 " + confirmed + "/" + total + " · " + String.join(" / ", results);
        preferences(this).edit().putString("last_result", summary)
                .putLong("last_result_at", System.currentTimeMillis()).apply();
        step = Step.FINISH;
        Notifier.clearActionHint(this);
        accounts = Collections.emptyList();

        if (!targetOpened) {
            finishDisplay(summary);
            return;
        }
        recentRechecked = false;
        recentTriedDismiss = false;
        recentSwiped = false;
        recentSwipeAttempts = 0;
        removeOwnTasks();
        if (performGlobalAction(GLOBAL_ACTION_HOME)) {
            handler.postDelayed(() -> openRecentForCleanup(summary), 275);
        } else {
            openRecentForCleanup(summary);
        }
    }

    private boolean recentRechecked;

    private void openRecentForCleanup(String summary) {
        recentsPollUntil = SystemClock.uptimeMillis() + 1_000;
        if (performGlobalAction(GLOBAL_ACTION_RECENTS)) {
            handler.postDelayed(() -> dismissRecent(summary), 120);
        } else {
            finishDisplay(summary + " · 최근 앱을 열 수 없음");
        }
    }

    private void dismissRecent(String summary) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null && inRecents(root)) {
            ScreenNodes screen = new ScreenNodes(root);
            AccessibilityNodeInfo card = screen.exact("이니스프리");
            if (card == null && recentTriedDismiss) {
                finishDisplay(summary);
                return;
            }
            if (card != null && (!recentTriedDismiss || recentSwipeAttempts < 2
                    && SystemClock.uptimeMillis() >= recentDismissUntil)) {
                Rect box = ScreenNodes.bounds(card);
                if (box.intersect(0, 0, width(), height())
                        && box.width() > width() * .10f && box.height() > height() * .25f) {
                    float startY = box.top + box.height() * .70f;
                    recentSwiped = gesture(box.centerX(), startY, box.centerX(),
                            height() * .10f, recentSwipeAttempts == 0 ? 260 : 360);
                    if (recentSwiped) recentSwipeAttempts++;
                    boolean dismissedByAction = !recentSwiped && !recentTriedDismiss
                            && card.performAction(AccessibilityNodeInfo.ACTION_DISMISS);
                    recentTriedDismiss = dismissedByAction || recentSwiped;
                    if (recentTriedDismiss) {
                        recentDismissUntil = SystemClock.uptimeMillis() + (recentSwiped ? 1_000 : 300);
                        handler.postDelayed(() -> dismissRecent(summary), dismissedByAction ? 120
                                : recentSwipeAttempts == 1 ? 320 : 420);
                        return;
                    }
                }
            }
            if (recentTriedDismiss) {
                if (SystemClock.uptimeMillis() < recentDismissUntil) {
                    handler.postDelayed(() -> dismissRecent(summary), 100);
                    return;
                }
                finishDisplay(summary + " · 이니스프리 최근 앱 제거 확인 필요");
                return;
            }
        }
        if (SystemClock.uptimeMillis() < (recentTriedDismiss ? recentDismissUntil : recentsPollUntil)) {
            handler.postDelayed(() -> dismissRecent(summary), 100);
        } else if (recentTriedDismiss && !recentRechecked && root != null
                && "com.sec.android.app.launcher".contentEquals(String.valueOf(root.getPackageName()))) {
            // One UI returns home immediately when the last card is removed.
            recentRechecked = true;
            recentDismissUntil = SystemClock.uptimeMillis() + 1200;
            openRecentForCleanup(summary);
        } else {
            finishDisplay(summary + " · 이니스프리 최근 앱 카드 확인 필요");
        }
    }

    private boolean inRecents(AccessibilityNodeInfo root) {
        if (root.getPackageName() == null) return false;
        String name = root.getPackageName().toString();
        ComponentName home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .resolveActivity(getPackageManager());
        boolean supportedLauncher = "com.sec.android.app.launcher".equals(name)
                || "com.android.systemui".equals(name)
                || home != null && home.getPackageName().equals(name);
        if (!supportedLauncher) return false;
        ScreenNodes screen = new ScreenNodes(root);
        return screen.exact("모두 닫기", "모두 지우기", "Clear all", "최근 실행한 앱이 없습니다",
                "최근 사용한 앱이 없습니다", "최근에 사용한 앱이 없습니다", "최근 앱 없음", "No recent apps") != null
                || screen.contains("고급 옵션, 이니스프리");
    }

    private void removeOwnTasks() {
        ActivityManager manager = getSystemService(ActivityManager.class);
        for (ActivityManager.AppTask task : manager.getAppTasks()) {
            ActivityManager.RecentTaskInfo info = task.getTaskInfo();
            if (info != null && info.baseActivity != null
                    && MainActivity.class.getName().equals(info.baseActivity.getClassName())) {
                task.finishAndRemoveTask();
            }
        }
    }

    private void finishDisplay(String summary) {
        removeOwnTasks();
        if (targetOpened && !restorePreviousApp()) performGlobalAction(GLOBAL_ACTION_HOME);
        handler.postDelayed(() -> {
            String message = summary;
            if (restoreScreenOff && !performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)) {
                message += " · 화면 끄기 확인 필요";
            }
            closeCover();
            releaseWakeLock();
            step = null;
            record(this, message);
        }, restoreScreenOff ? 220 : 100);
    }

    private boolean restorePreviousApp() {
        if (!screenWasOn || previousPackage == null || TARGET.equals(previousPackage)
                || getPackageName().equals(previousPackage)
                || "com.android.systemui".equals(previousPackage)
                || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false;
        try {
            getPackageManager().getLaunchIntentSenderForPackage(previousPackage)
                    .sendIntent(this, 0, null, null, null);
            return true;
        } catch (Exception exception) {
            return false;
        }
    }

    private void openCover(boolean opaque) {
        closeCover();
        windowManager = getSystemService(WindowManager.class);
        View overlay = new View(this);
        overlay.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        overlay.setBackgroundColor(opaque ? Color.BLACK : Color.TRANSPARENT);
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                opaque ? PixelFormat.OPAQUE : PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        if (opaque) {
            params.screenBrightness = .01f;
            params.flags |= WindowManager.LayoutParams.FLAG_SECURE;
        }
        try {
            windowManager.addView(overlay, params);
            cover = overlay;
        } catch (RuntimeException exception) {
            if (opaque) {
                if (step == null) enter(Step.WAKE, SCREEN_TIMEOUT, 0);
                finish("프라이버시 커튼을 표시하지 못했습니다.");
            }
        }
    }

    private void closeCover() {
        if (cover != null) {
            if (cover.isAttachedToWindow()) windowManager.removeViewImmediate(cover);
            cover = null;
        }
    }

    private void releaseWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        wakeLock = null;
    }

    private boolean click(AccessibilityNodeInfo node) {
        if (node == null || !TARGET.contentEquals(node.getPackageName())) return false;
        Rect box = ScreenNodes.bounds(node);
        AccessibilityNodeInfo candidate = node;
        for (int depth = 0; candidate != null && depth < 3; depth++) {
            Rect candidateBounds = ScreenNodes.bounds(candidate);
            if (!TARGET.contentEquals(candidate.getPackageName())
                    || candidateBounds.height() > height() * .38f) break;
            if (candidate.isEnabled() && candidate.isClickable()
                    && candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
            candidate = candidate.getParent();
        }
        return node.isEnabled() && !box.isEmpty()
                && gesture(box.centerX(), box.centerY(), box.centerX(), box.centerY(), 65);
    }

    private void swipe(float x0, float y0, float x1, float y1, long duration) {
        gesture(x0 * width(), y0 * height(), x1 * width(), y1 * height(), duration);
    }

    private boolean gesture(float x0, float y0, float x1, float y1, long duration) {
        return gesture(x0, y0, x1, y1, duration, null);
    }

    private boolean gesture(float x0, float y0, float x1, float y1, long duration,
                            GestureResultCallback callback) {
        Path path = new Path();
        path.moveTo(x0, y0);
        path.lineTo(x1, y1);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, duration)).build();
        return dispatchGesture(gesture, callback, handler);
    }

    private DisplayMetrics metrics() {
        DisplayMetrics metrics = new DisplayMetrics();
        getSystemService(WindowManager.class).getDefaultDisplay().getRealMetrics(metrics);
        return metrics;
    }

    private int width() {
        return metrics().widthPixels;
    }

    private int height() {
        return metrics().heightPixels;
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(ScheduleManager.PREFS, Context.MODE_PRIVATE);
    }

    private static void record(Context context, String message) {
        preferences(context).edit().putString("last_result", message)
                .putLong("last_result_at", System.currentTimeMillis()).apply();
        Notifier.show(context, "이니스프리 자동 출석 결과", message);
    }
}
