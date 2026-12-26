package com.codex.innisfreeattendance;

import android.graphics.Rect;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

final class ScreenNodes {
    private final List<AccessibilityNodeInfo> visible = new ArrayList<>();

    ScreenNodes(AccessibilityNodeInfo root) {
        ArrayDeque<AccessibilityNodeInfo> pending = new ArrayDeque<>();
        pending.add(root);
        int visited = 0;
        while (!pending.isEmpty() && visited++ < 2000) {
            AccessibilityNodeInfo node = pending.remove();
            if (node.isVisibleToUser() && !bounds(node).isEmpty()) visible.add(node);
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) pending.add(child);
            }
        }
    }

    AccessibilityNodeInfo exact(String... labels) {
        for (String label : labels) {
            for (AccessibilityNodeInfo node : visible) {
                if (matches(node.getText(), label, true)
                        || matches(node.getContentDescription(), label, true)) return node;
            }
        }
        return null;
    }

    record AttendanceControl(AccessibilityNodeInfo action, Rect bounds) {}

    AttendanceControl attendanceControl(String packageName, int screenWidth, int screenHeight) {
        AttendanceControl fallback = null;
        for (AccessibilityNodeInfo label : visible) {
            if (!label.isEnabled() || !TextUtils.equals(packageName, label.getPackageName())
                    || !(AttendanceStatus.isAttendanceButtonLabel(label.getText())
                    || AttendanceStatus.isAttendanceButtonLabel(label.getContentDescription()))) continue;

            Rect labelBox = bounds(label);
            if (labelBox.centerX() <= 0 || labelBox.centerX() >= screenWidth) continue;
            AccessibilityNodeInfo control = label;
            for (int depth = 0; control != null && depth < 3; depth++, control = control.getParent()) {
                if (!control.isEnabled() || !TextUtils.equals(packageName, control.getPackageName())) break;
                Rect box = bounds(control);
                if (control.isVisibleToUser() && control.isClickable()
                        && box.contains(labelBox.centerX(), labelBox.centerY())
                        && box.centerX() > 0 && box.centerX() < screenWidth
                        && AttendanceStatus.canClickControl(box.centerY(), box.height(), screenHeight)) {
                    return new AttendanceControl(control, box);
                }
            }
            if (fallback == null
                    && AttendanceStatus.canTap(labelBox.centerY(), labelBox.height(), screenHeight)) {
                fallback = new AttendanceControl(null, labelBox);
            }
        }
        return fallback;
    }

    AccessibilityNodeInfo logoutButton(int width, int height) {
        AccessibilityNodeInfo best = null;
        for (AccessibilityNodeInfo node : visible) {
            if (!node.isEnabled() || !(isLogoutLabel(node.getText())
                    || isLogoutLabel(node.getContentDescription()))) continue;
            Rect box = bounds(node);
            if (box.centerX() <= 0 || box.centerX() >= width || box.centerY() <= 0
                    || box.centerY() >= height || box.height() > height / 5) continue;
            if (best == null || node.isClickable() && !best.isClickable()) best = node;
        }
        return best;
    }

    private static boolean isLogoutLabel(CharSequence value) {
        return value != null && value.toString().replaceAll("[\\s\\p{Z}]+", "").equals("로그아웃");
    }

    boolean scrollDown() {
        for (AccessibilityNodeInfo node : visible) {
            if (node.isScrollable()
                    && node.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN)
                    && node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.getId())) {
                return true;
            }
        }
        return false;
    }

    AccessibilityNodeInfo attendanceBanner() {
        for (AccessibilityNodeInfo node : visible) {
            if (node.isEnabled() && (AttendanceStatus.isAttendanceBanner(node.getText())
                    || AttendanceStatus.isAttendanceBanner(node.getContentDescription()))) return node;
        }
        return null;
    }

    boolean showsAlreadyCheckedLabel() {
        for (AccessibilityNodeInfo node : visible) {
            if (AttendanceStatus.isAlreadyCheckedLabel(node.getText())
                    || AttendanceStatus.isAlreadyCheckedLabel(node.getContentDescription())) return true;
        }
        return false;
    }

    boolean hasMyPageHeading(int screenHeight) {
        for (AccessibilityNodeInfo node : visible) {
            if ((matches(node.getText(), "마이페이지", true)
                    || matches(node.getContentDescription(), "마이페이지", true))
                    && bounds(node).centerY() < screenHeight * .4f) return true;
        }
        return false;
    }

    boolean requiresLoginIntervention() {
        for (AccessibilityNodeInfo node : visible) {
            if (AttendanceStatus.requiresLoginIntervention(node.getText())
                    || AttendanceStatus.requiresLoginIntervention(node.getContentDescription())) return true;
        }
        return false;
    }

    boolean contains(String... labels) {
        for (String label : labels) {
            for (AccessibilityNodeInfo node : visible) {
                if (matches(node.getText(), label, false)
                        || matches(node.getContentDescription(), label, false)) return true;
            }
        }
        return false;
    }

    AccessibilityNodeInfo byId(String id) {
        for (AccessibilityNodeInfo node : visible) {
            String resourceId = node.getViewIdResourceName();
            if (resourceId != null && (resourceId.equals(id) || resourceId.endsWith("/" + id))) {
                return node;
            }
        }
        return null;
    }

    AccessibilityNodeInfo myTab(int screenWidth, int screenHeight) {
        return visible.stream()
                .filter(node -> MyNavigation.isMyTabLabel(node.getText())
                        || MyNavigation.isMyTabLabel(node.getContentDescription()))
                .filter(node -> {
                    Rect box = bounds(node);
                    return box.centerX() > screenWidth * .68f && box.centerX() < screenWidth
                            && box.centerY() > screenHeight * .68f && box.centerY() < screenHeight
                            && box.height() < screenHeight * .25f;
                })
                .max(Comparator.comparingInt(node -> bounds(node).centerY()))
                .orElse(null);
    }

    AccessibilityNodeInfo homeTab(int screenWidth, int screenHeight) {
        for (AccessibilityNodeInfo node : visible) {
            if (!matches(node.getText(), "홈버튼", true)
                    && !matches(node.getContentDescription(), "홈버튼", true)) continue;
            Rect box = bounds(node);
            if (box.centerX() > screenWidth * .35f && box.centerX() < screenWidth * .65f
                    && box.centerY() > screenHeight * .78f && box.centerY() < screenHeight
                    && box.height() < screenHeight * .15f) return node;
        }
        return null;
    }

    AccessibilityNodeInfo deviceNoticeOptOut() {
        if (!contains("기기 알림 설정을 켜주세요")) return null;
        return exact("14일간 보지 않기", "14일간 보지않기");
    }

    AccessibilityNodeInfo startupNoticeOption() {
        return exact("오늘 그만 보기", "오늘 하루 보지 않기", "오늘 하루 보지않기",
                "오늘은 그만 보기", "오늘은 그만보기", "오늘 하루 그만 보기");
    }

    AccessibilityNodeInfo startupClose(int screenWidth, int screenHeight) {
        AccessibilityNodeInfo footerDismiss = startupNoticeOption();
        if (footerDismiss != null) {
            Rect footer = bounds(footerDismiss);
            for (AccessibilityNodeInfo node : visible) {
                if (!matches(node.getText(), "닫기", true)
                        && !matches(node.getContentDescription(), "닫기", true)) continue;
                Rect box = bounds(node);
                if (box.centerX() > screenWidth * .75f && box.centerY() > screenHeight * .75f
                        && Math.abs(box.centerY() - footer.centerY()) < screenHeight * .035f) return node;
            }
        }
        boolean knownPopup = exact("오늘 하루 보지 않기", "오늘은 그만 보기", "오늘은 그만보기",
                "오늘 하루 그만 보기") != null;
        boolean home = homeTab(screenWidth, screenHeight) != null;
        if (!knownPopup && !home) return null;
        for (AccessibilityNodeInfo node : visible) {
            if (!matches(node.getText(), "닫기", true)
                    && !matches(node.getContentDescription(), "닫기", true)) continue;
            Rect box = bounds(node);
            if (knownPopup || box.centerX() > screenWidth * .8f
                    && box.centerY() < screenHeight * .3f
                    && box.height() < screenHeight * .12f) return node;
        }
        return null;
    }

    boolean showsLoginPrompt() {
        StringBuilder labels = new StringBuilder();
        for (AccessibilityNodeInfo node : visible) {
            if (node.getText() != null) labels.append(node.getText());
            if (node.getContentDescription() != null) labels.append(node.getContentDescription());
        }
        return MyNavigation.isLoginPrompt(labels.toString(), exact("확인") != null);
    }

    AccessibilityNodeInfo loginButton(AccessibilityNodeInfo password) {
        AccessibilityNodeInfo byId = byId("dologin");
        if (byId != null) return byId;
        return visible.stream()
                .filter(node -> node.isClickable()
                        && "android.widget.Button".contentEquals(node.getClassName())
                        && matches(node.getText(), "로그인", true)
                        && bounds(node).top >= bounds(password).bottom)
                .min(Comparator.comparingInt(node -> bounds(node).top))
                .orElse(null);
    }

    AccessibilityNodeInfo loginEntry() {
        return visible.stream()
                .filter(node -> matches(node.getText(), "로그인", true)
                        || matches(node.getContentDescription(), "로그인", true))
                .max(Comparator.comparingInt(node -> bounds(node).centerY()))
                .orElseGet(() -> visible.stream()
                        .filter(node -> MyNavigation.isGuestEntry(node.getText())
                                || MyNavigation.isGuestEntry(node.getContentDescription()))
                        .findFirst().orElse(null));
    }

    AccessibilityNodeInfo checkedOption(String label) {
        AccessibilityNodeInfo text = exact(label);
        if (text == null) return null;
        Rect anchor = bounds(text);
        for (AccessibilityNodeInfo node : visible) {
            if (node.isCheckable() && node.isChecked()) {
                Rect candidate = bounds(node);
                if (candidate.bottom > anchor.top && candidate.top < anchor.bottom
                        && Math.abs(candidate.centerX() - anchor.centerX()) < anchor.width() * 1.25) {
                    return node;
                }
            }
        }
        return null;
    }

    static boolean setText(AccessibilityNodeInfo node, String value) {
        Bundle arguments = new Bundle();
        arguments.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value);
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments);
    }

    static Rect bounds(AccessibilityNodeInfo node) {
        Rect box = new Rect();
        node.getBoundsInScreen(box);
        return box;
    }

    private static boolean matches(CharSequence value, String label, boolean exact) {
        if (value == null) return false;
        String text = value.toString().trim();
        return exact ? text.equals(label) : text.contains(label);
    }
}
