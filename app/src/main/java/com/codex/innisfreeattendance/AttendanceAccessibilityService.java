package com.codex.innisfreeattendance;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.ActivityManager;
import android.app.KeyguardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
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
    private static final long SCREEN_TIMEOUT = 24_000;
    private static final long LOGIN_TIMEOUT = 35_000;
    private static final long MANUAL_TIMEOUT = 10 * 60_000;
    private static AttendanceAccessibilityService instance;

    private enum Step {
        OPEN_MY, SEEK_LOGOUT, CONFIRM_LOGOUT, WAIT_LOGOUT, OPEN_LOGIN,
        FILL_LOGIN, SUBMIT_LOGIN, WAIT_LOGIN, MANUAL_LOGIN, OPEN_ATTENDANCE, SEEK_ATTENDANCE,
        WAIT_ATTENDANCE, WAKE, FINISH
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable poll = this::process;
    private final List<String> results = new ArrayList<>();
    private List<LoginCredentials.Account> accounts = Collections.emptyList();
    private Step step;
    private long deadline;
    private int index;
    private int confirmed;
    private boolean screenWasOn;
    private boolean privacy;
    private boolean targetOpened;
    private boolean signedIn;
    private boolean dismissedLoginOptions;
    private boolean triedLogoutFling;
    private boolean hidLoginKeyboard;
    private long nextMyTapAt;
    private boolean triedStartupClose;
    private boolean restoreScreenOff;
    private String previousPackage;
    private View cover;
    private WindowManager windowManager;
    private PowerManager.WakeLock wakeLock;
    private int recentScans;
    private boolean recentTriedDismiss;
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
            instance.start();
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
        // Polling is bounded and runs only while a user-configured session is active.
    }

    @Override
    public void onInterrupt() {
        if (step != null && step != Step.FINISH) finish("Android가 자동 출석을 중단했습니다.");
    }

    @Override
    public void onDestroy() {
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
        privacy = !screenWasOn && preferences(this).getBoolean(ScheduleManager.KEY_PRIVACY_CURTAIN, true);
        AccessibilityNodeInfo root = getRootInActiveWindow();
        previousPackage = root == null || root.getPackageName() == null ? null : root.getPackageName().toString();
        index = 0;
        confirmed = 0;
        results.clear();

        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, getPackageName() + ":attendance");
        wakeLock.acquire((MANUAL_TIMEOUT + 2 * SCREEN_TIMEOUT) * Math.max(1, accounts.size()));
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

    private void onWake(boolean dismissed) {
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

    private void launchTarget(Intent target) {
        openCover(privacy);
        if (step == Step.FINISH) return;
        try {
            startActivity(target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            targetOpened = true;
            enter(Step.OPEN_MY, SCREEN_TIMEOUT, 650);
        } catch (RuntimeException exception) {
            finish("이니스프리 앱을 열 수 없습니다.");
        }
    }

    private void enter(Step next, long timeout, long delay) {
        if (next == Step.SEEK_LOGOUT) triedLogoutFling = false;
        if (next == Step.SUBMIT_LOGIN) hidLoginKeyboard = false;
        if (next == Step.OPEN_LOGIN) nextMyTapAt = SystemClock.uptimeMillis() + 900;
        if (next == Step.OPEN_MY) triedStartupClose = false;
        step = next;
        deadline = SystemClock.uptimeMillis() + timeout;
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

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || !TARGET.contentEquals(root.getPackageName())) {
            retry(step == Step.SUBMIT_LOGIN || step == Step.WAIT_LOGOUT
                    || step == Step.OPEN_LOGIN ? 120 : 500);
            return;
        }
        ScreenNodes screen = new ScreenNodes(root);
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
            default -> retry(500);
        }
    }

    private void openMy(ScreenNodes screen) {
        if (screen.byId("loginid") != null) {
            if (accounts.isEmpty()) waitForHuman();
            else enter(Step.FILL_LOGIN, SCREEN_TIMEOUT, 0);
            return;
        }

        boolean onMyPage = screen.hasMyPageHeading(height());
        if (screen.exact("출석체크 완료", "이미 출석체크 하셨습니다.") != null
                || screen.showsAlreadyCheckedLabel() && screen.exact("확인") != null) {
            click(screen.exact("확인"));
        } else if (screen.exact("이벤트") != null
                && (screen.contains("나의 출석일수") || screen.showsAlreadyCheckedLabel())) {
            performGlobalAction(GLOBAL_ACTION_BACK);
        } else if (screen.exact("오늘 출석 체크 하셨어요?") != null) {
            enter(signedIn ? Step.OPEN_ATTENDANCE : Step.SEEK_LOGOUT, SCREEN_TIMEOUT, 0);
            return;
        } else if (screen.logoutButton(width(), height()) != null
                || onMyPage && screen.loginEntry() == null) {
            enter(signedIn ? Step.OPEN_ATTENDANCE : Step.SEEK_LOGOUT, SCREEN_TIMEOUT, 0);
            return;
        } else if (onMyPage && click(screen.loginEntry())) {
            enter(Step.OPEN_LOGIN, SCREEN_TIMEOUT, 450);
            return;
        } else if (!onMyPage) {
            if (!triedStartupClose && click(screen.startupClose(width(), height()))) {
                triedStartupClose = true;
            } else {
                tapMyTab(screen);
            }
        }
        retry(500);
    }

    private boolean tapMyTab(ScreenNodes screen) {
        int screenWidth = width();
        int screenHeight = height();
        AccessibilityNodeInfo tab = screen.myTab(screenWidth, screenHeight);
        if (tab != null) {
            Rect box = ScreenNodes.bounds(tab);
            return gesture(box.centerX(), box.centerY(), box.centerX(), box.centerY(), 65);
        }
        AccessibilityNodeInfo home = screen.homeTab(screenWidth, screenHeight);
        if (home == null) return false;
        float x = screenWidth * .90f;
        int y = ScreenNodes.bounds(home).centerY();
        return gesture(x, y, x, y, 65);
    }

    private void seekLogout(ScreenNodes screen) {
        if (screen.byId("loginid") != null && screen.byId("loginpassword") != null) {
            enter(Step.OPEN_LOGIN, SCREEN_TIMEOUT, 0);
            return;
        }
        AccessibilityNodeInfo logout = screen.logoutButton(width(), height());
        if (click(logout)) {
            enter(Step.CONFIRM_LOGOUT, SCREEN_TIMEOUT, 170);
            return;
        }
        if (screen.hasMyPageHeading(height()) && click(screen.loginEntry())) {
            enter(Step.OPEN_LOGIN, SCREEN_TIMEOUT, 270);
            return;
        }
        if (!triedLogoutFling) {
            triedLogoutFling = true;
            swipe(.48f, .80f, .48f, .13f, 105);
            retry(480);
        } else {
            if (!screen.scrollDown()) swipe(.48f, .75f, .48f, .20f, 135);
            retry(320);
        }
    }

    private void confirmLogout(ScreenNodes screen) {
        if (screen.contains("로그아웃 하시겠습니까", "로그아웃하시겠습니까", "로그 아웃 하시겠습니까")) {
            if (click(screen.exact("확인"))) {
                enter(Step.WAIT_LOGOUT, SCREEN_TIMEOUT, 100);
                return;
            }
        } else {
            AccessibilityNodeInfo logout = screen.logoutButton(width(), height());
            if (logout != null) {
                Rect button = ScreenNodes.bounds(logout);
                gesture(button.centerX(), button.centerY(), button.centerX(), button.centerY(), 65);
            } else if (screen.byId("loginid") != null || screen.loginEntry() != null
                    && screen.exact("오늘 출석 체크 하셨어요?") == null) {
                enter(Step.OPEN_LOGIN, SCREEN_TIMEOUT, 0);
                return;
            }
        }
        retry(220);
    }

    private void waitLogout(ScreenNodes screen) {
        if (screen.logoutButton(width(), height()) == null
                && !screen.contains("로그아웃 하시겠습니까", "로그아웃하시겠습니까", "로그 아웃 하시겠습니까")
                && screen.exact("오늘 출석 체크 하셨어요?") == null) {
            if (screen.byId("loginid") != null || screen.loginEntry() != null) {
                enter(Step.OPEN_LOGIN, SCREEN_TIMEOUT, 0);
                return;
            }
            if (tapMyTab(screen)) {
                enter(Step.OPEN_LOGIN, SCREEN_TIMEOUT, 110);
                return;
            }
        }
        retry(120);
    }

    private void openLogin(ScreenNodes screen) {
        if (screen.byId("loginid") != null && screen.byId("loginpassword") != null) {
            if (accounts.isEmpty()) waitForHuman();
            else enter(Step.FILL_LOGIN, SCREEN_TIMEOUT, 0);
            return;
        }
        boolean opened = click(screen.loginEntry());
        if (!opened && SystemClock.uptimeMillis() >= nextMyTapAt
                && !screen.hasMyPageHeading(height()) && tapMyTab(screen)) {
            nextMyTapAt = SystemClock.uptimeMillis() + 900;
        }
        retry(opened ? 270 : 130);
    }

    private void fillLogin(ScreenNodes screen) {
        AccessibilityNodeInfo username = screen.byId("loginid");
        AccessibilityNodeInfo password = screen.byId("loginpassword");
        if (username == null || password == null || !username.isEditable() || !password.isEditable()
                || !password.isPassword()
                || !TARGET.contentEquals(username.getPackageName())
                || !TARGET.contentEquals(password.getPackageName())) {
            retry(450);
            return;
        }
        if (!dismissedLoginOptions) {
            for (String option : Arrays.asList("자동로그인", "아이디 저장")) {
                AccessibilityNodeInfo checked = screen.checkedOption(option);
                if (checked != null && click(checked)) {
                    retry(400);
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
        enter(Step.SUBMIT_LOGIN, 5_000, 100);
    }

    private void submitLogin(ScreenNodes screen) {
        AccessibilityNodeInfo password = screen.byId("loginpassword");
        AccessibilityNodeInfo username = screen.byId("loginid");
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
                        if (step == Step.SUBMIT_LOGIN) enter(Step.WAIT_LOGIN, LOGIN_TIMEOUT, 160);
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
                + "으로 로그인을 마쳐주세요. 최대 10분 기다립니다.");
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
                || screen.exact("오늘 출석 체크 하셨어요?") != null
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
            retry(250);
            return;
        }
        if (!screen.hasMyPageHeading(height())) tapMyTab(screen);
        retry(800);
    }

    private void openAttendance(ScreenNodes screen) {
        if (screen.showsAlreadyCheckedLabel()) {
            click(screen.exact("확인"));
            accountComplete(AttendanceStatus.Result.ALREADY);
            return;
        }
        if (click(screen.exact("오늘 출석 체크 하셨어요?"))) {
            enter(Step.SEEK_ATTENDANCE, SCREEN_TIMEOUT, 600);
            return;
        }
        if (screen.contains("나의 출석일수") && screen.exact("이벤트") != null) {
            enter(Step.SEEK_ATTENDANCE, SCREEN_TIMEOUT, 0);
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
        swipe(.51f, .27f, .51f, .86f, 380);
        retry(650);
    }

    private void attendance(ScreenNodes screen) {
        if (screen.byId("loginid") != null) {
            waitForHuman();
            return;
        }
        boolean event = screen.contains("나의 출석일수") || screen.exact("이벤트") != null;
        boolean submitted = step == Step.WAIT_ATTENDANCE;
        boolean completionDialog = screen.exact("출석체크 완료", "출석 체크 완료") != null;
        boolean completeButton = event && screen.exact("출석완료", "출석 완료") != null;
        boolean already = screen.showsAlreadyCheckedLabel()
                || screen.contains("이미 출석체크", "이미 출석 체크", "이미 출석하셨");
        AttendanceStatus.Result result = AttendanceStatus.confirmed(
                submitted, completionDialog, completeButton, already);
        if (result != null) {
            if (completionDialog || already) click(screen.exact("확인"));
            accountComplete(result);
            return;
        }
        if (!submitted && event && click(screen.exact("출석체크", "출석 체크"))) {
            enter(Step.WAIT_ATTENDANCE, SCREEN_TIMEOUT, 550);
            return;
        }
        if (!submitted && event) scrollDown();
        retry(600);
    }

    private void accountComplete(AttendanceStatus.Result result) {
        results.add(accountLabel() + " " + result.label);
        if (result.verified) confirmed++;
        if (accounts.isEmpty() || ++index >= accounts.size()) {
            handler.postDelayed(() -> finish(null), 550);
            return;
        }
        signedIn = false;
        dismissedLoginOptions = false;
        enter(Step.OPEN_MY, SCREEN_TIMEOUT, 850);
    }

    private String accountLabel() {
        return accounts.isEmpty() ? "현재 계정" : (index + 1) + "번 계정";
    }

    private String stepDescription() {
        return switch (step) {
            case OPEN_MY -> "마이페이지 열기";
            case SEEK_LOGOUT, CONFIRM_LOGOUT, WAIT_LOGOUT -> "이전 계정 로그아웃";
            case OPEN_LOGIN, FILL_LOGIN, SUBMIT_LOGIN, WAIT_LOGIN -> "로그인 확인";
            case MANUAL_LOGIN -> "직접 로그인 대기";
            case OPEN_ATTENDANCE, SEEK_ATTENDANCE -> "출석 이벤트 찾기";
            case WAIT_ATTENDANCE -> "서버 출석 결과 확인";
            case WAKE -> "화면 켜기";
            case FINISH -> "최근 앱 정리";
        };
    }

    private void finish(String interruption) {
        if (step == null || step == Step.FINISH) return;
        handler.removeCallbacksAndMessages(null);
        if (interruption != null) results.add(accountLabel() + " · " + interruption);
        int total = Math.max(1, accounts.size());
        String summary = "출석 확인 " + confirmed + "/" + total + " · " + String.join(" / ", results);
        step = Step.FINISH;
        Notifier.clearActionHint(this);
        accounts = Collections.emptyList();

        if (!targetOpened) {
            finishDisplay(summary);
            return;
        }
        recentScans = 0;
        recentTriedDismiss = false;
        if (performGlobalAction(GLOBAL_ACTION_RECENTS)) {
            handler.postDelayed(() -> dismissRecent(summary), 800);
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
            if (card != null && !recentTriedDismiss) {
                Rect box = ScreenNodes.bounds(card);
                if (box.width() > width() * .2f && box.height() > height() * .25f
                        && box.centerX() > width() * .20 && box.centerX() < width() * .80) {
                    recentTriedDismiss = card.performAction(AccessibilityNodeInfo.ACTION_DISMISS)
                            || gesture(box.centerX(), box.centerY(), box.centerX(), height() * .05f, 425);
                    if (recentTriedDismiss) {
                        handler.postDelayed(() -> dismissRecent(summary), 950);
                        return;
                    }
                }
            }
            if (recentTriedDismiss) {
                finishDisplay(summary + " · 이니스프리 최근 앱 제거 확인 필요");
                return;
            }
            if (recentScans >= 1 && recentScans <= 5) {
                if (recentScans < 3) swipe(.25f, .59f, .79f, .59f, 400);
                else swipe(.76f, .59f, .22f, .59f, 400);
            }
        }
        if (++recentScans <= 6) {
            handler.postDelayed(() -> dismissRecent(summary), 550);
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
        return screen.exact("모두 닫기", "모두 지우기", "Clear all") != null
                || screen.contains("고급 옵션, 이니스프리");
    }

    private void finishDisplay(String summary) {
        ActivityManager manager = getSystemService(ActivityManager.class);
        for (ActivityManager.AppTask task : manager.getAppTasks()) {
            ActivityManager.RecentTaskInfo info = task.getTaskInfo();
            if (info != null && info.baseActivity != null
                    && MainActivity.class.getName().equals(info.baseActivity.getClassName())) {
                task.finishAndRemoveTask();
            }
        }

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
        }, 450);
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

    private void scrollDown() {
        swipe(.51f, .83f, .51f, .23f, 420);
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
