package com.codex.innisfreeattendance;

final class MyNavigation {
    private MyNavigation() {}

    enum Action { BACK, WAIT, MY_TAB, LOGOUT }

    static final class SwitchRecovery {
        private boolean used;

        void reset() { used = false; }

        boolean ready(long elapsed) { return !used && elapsed >= 8000; }

        boolean take(long elapsed, boolean loginField, boolean intervention) {
            if (!ready(elapsed) || loginField || intervention) return false;
            used = true;
            return true;
        }
    }

    static final class PageSettle {
        private long started, changed;
        private int orderY;

        void start(long now) {
            started = changed = now;
            orderY = 0;
        }

        boolean ready(int y, long now) {
            if (Math.abs(orderY - y) > 2) {
                changed = now;
                orderY = y;
            }
            return now - started >= (y > 0 ? 1400 : 4000) && now - changed >= 800;
        }
    }

    static final class LogoutAttempt {
        private boolean retried;
        private long scrolledAt;

        void start(boolean retry) {
            retried = retry;
            scrolledAt = -1;
        }

        boolean shouldScroll(boolean myPage, int logoutY, int height, boolean topVisible, long now) {
            boolean clipped = logoutY >= height * .85f;
            if (!myPage || logoutY != 0 && !clipped) return false;
            // A dispatched swipe can be lost while the WebView is still laying out the page.
            return scrolledAt < 0 || retryLogout(now - scrolledAt, topVisible || clipped);
        }

        void scrolled(long now) {
            if (scrolledAt >= 0) retried = true;
            scrolledAt = now;
        }

        boolean retryLogout(long elapsed, boolean stillSignedIn) {
            return stillSignedIn && !retried && elapsed >= 1800;
        }
    }

    static boolean measuredFooter(int x, int y, int width, int height) {
        // The 720x1544 WebView sometimes retains pre-layout bounds over the employee row.
        return width == 720 && height == 1544
                && x >= 510 && x <= 538 && y >= 620 && y <= 685;
    }

    static boolean logoutTarget(int x, int y, int width, int height, int employeeY) {
        return x > 0 && x < width && y > height * .10f && y < height * .85f
                && (employeeY == 0 || y < employeeY - height * .015f);
    }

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

    static boolean pageEvent(String text) {
        return text.contains("마이페이지") || text.contains("멤버시네요") || text.contains("출석");
    }

    static boolean confirmButton(boolean sameWindow, boolean enabled, int x, int y, int w, int h) {
        return sameWindow && enabled && x > w * .55f && x < w && y > h * .44f && y < h * .71f;
    }

    static boolean isLogoutPrompt(String text) {
        String compact = text.replaceAll("[\\s\\p{Z}]+", "");
        return compact.contains("로그아웃하시겠습니까");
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
