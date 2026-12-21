package com.codex.innisfreeattendance;

import android.graphics.Rect;
import android.os.Bundle;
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

    boolean showsAlreadyCheckedLabel() {
        for (AccessibilityNodeInfo node : visible) {
            if (AttendanceStatus.isAlreadyCheckedLabel(node.getText())
                    || AttendanceStatus.isAlreadyCheckedLabel(node.getContentDescription())) return true;
        }
        return false;
    }

    boolean hasMyPageHeading(int screenHeight) {
        for (AccessibilityNodeInfo node : visible) {
            if (matches(node.getText(), "마이페이지", true)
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
                .filter(node -> matches(node.getText(), "마이페이지", true)
                        || matches(node.getContentDescription(), "마이페이지", true))
                .filter(node -> {
                    Rect box = bounds(node);
                    return box.centerX() > screenWidth * .68f && box.centerY() > screenHeight * .6f
                            && box.height() < screenHeight * .25f;
                })
                .max(Comparator.comparingInt(node -> bounds(node).centerY()))
                .orElse(null);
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
                .orElse(null);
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
