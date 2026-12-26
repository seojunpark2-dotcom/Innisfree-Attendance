package com.codex.innisfreeattendance;

final class MyNavigation {
    private MyNavigation() {}

    enum Action { BACK, WAIT, MY_TAB, LOGOUT }

    static final class ReturnPath {
        private long sentAt = -1;
        private boolean tappedMy;

        void reset() { sentAt = -1; tappedMy = false; }

        void myTapped() { tappedMy = true; }

        void sendBack(long now, java.util.function.BooleanSupplier button,
                      java.util.function.BooleanSupplier system) {
            if (sentAt < 0 && !tappedMy && (button.getAsBoolean() || system.getAsBoolean())) sentAt = now;
        }

        Action next(long now, boolean myPage, boolean tabsOnly) {
            if (myPage) return Action.LOGOUT;
            if (tappedMy) return Action.WAIT;
            if (tabsOnly && (sentAt < 0 || now - sentAt >= 1500)) return Action.MY_TAB;
            return sentAt < 0 ? Action.BACK : Action.WAIT;
        }
    }

    static boolean isLoginPrompt(String text, boolean hasConfirm) {
        String compact = text.replaceAll("[\\s\\p{Z}]+", "");
        return compact.contains("로그인하시겠습니까")
                && (hasConfirm || compact.contains("로그인이필요한서비스입니다"));
    }

    static boolean inspectUnknownAccount(long visibleSince, long now) {
        return visibleSince > 0 && now - visibleSince >= 2500;
    }

    static boolean startupAccountKnown(boolean logoutVisible, boolean memberGreeting, boolean alreadyChecked) {
        return logoutVisible || memberGreeting || alreadyChecked;
    }

    static boolean reopenLogin(long elapsed, boolean retried, boolean username, boolean password) {
        return !retried && !username && !password && elapsed >= 900;
    }

    static final class LogoutPosition {
        private int x, y;
        private long since = -1;

        void reset() { since = -1; }

        boolean stable(int centerX, int centerY, long now) {
            if (since < 0 || Math.abs(centerX - x) > 2 || Math.abs(centerY - y) > 2) {
                x = centerX;
                y = centerY;
                since = now;
                return false;
            }
            return now - since >= 180;
        }
    }

    static boolean retryLogout(long elapsed, boolean stillSignedIn, boolean retried) {
        return stillSignedIn && !retried && elapsed >= 2200;
    }

    static boolean isGuestEntry(CharSequence label) {
        return label != null && label.toString().replaceAll("[\\s\\p{Z}]+", "").equals("로그인/회원가입");
    }

    static boolean isMyTabLabel(CharSequence label) {
        if (label == null) return false;
        String compact = label.toString().replaceAll("[\\s\\p{Z}]+", "");
        compact = compact.replaceFirst("(버튼|탭)$", "");
        return compact.equals("마이페이지") || compact.equals("마이") || compact.equalsIgnoreCase("MY");
    }
}
