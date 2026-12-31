package com.codex.innisfreeattendance;

class MyNavigationCheck {
    public static void main(String[] args) {
        MyNavigation.PageSettle settle = new MyNavigation.PageSettle();
        settle.start(0);
        if (settle.ready(780, 100) || settle.ready(780, 1399)
                || settle.ready(692, 1400) || settle.ready(692, 2199)
                || !settle.ready(692, 2200)) throw new AssertionError("Page repositioned");
        settle.start(10000);
        if (settle.ready(780, 10100) || !settle.ready(780, 11400))
            throw new AssertionError("Stable order heading should release the swipe early");
        settle.start(20000);
        if (settle.ready(0, 23999) || !settle.ready(0, 24000))
            throw new AssertionError("Missing order heading");
        MyNavigation.LogoutAttempt attempt = new MyNavigation.LogoutAttempt();
        for (int account = 0; account < 3; account++) {
            attempt.start(false);
            if (attempt.shouldScroll(false, 0, 1544, true, 0)
                    || attempt.shouldScroll(true, 626, 1544, true, 0)
                    || !attempt.shouldScroll(true, 1455, 1544, true, 0)
                    || !attempt.shouldScroll(true, 0, 1544, false, 0))
                throw new AssertionError("Scroll only on My Page without reachable logout");
            attempt.scrolled(100);
            if (attempt.shouldScroll(true, 0, 1544, true, 1899)
                    || attempt.shouldScroll(true, 0, 1544, false, 2000)
                    || attempt.shouldScroll(false, 0, 1544, true, 2000)
                    || attempt.shouldScroll(true, 626, 1544, true, 2000)
                    || !attempt.shouldScroll(true, 0, 1544, true, 1900)
                    || !attempt.shouldScroll(true, 1455, 1544, false, 2000))
                throw new AssertionError("A dropped scroll must recover only with page evidence");
            attempt.scrolled(2000);
            if (attempt.shouldScroll(true, 0, 1544, true, 5000)
                    || attempt.retryLogout(5000, true)) throw new AssertionError("Unbounded logout retries");
        }
        attempt.start(false);
        attempt.scrolled(0);
        if (attempt.retryLogout(1799, true) || attempt.retryLogout(2600, false)
                || !attempt.retryLogout(1800, true)) throw new AssertionError("Logout retry");
        attempt.start(true);
        if (!attempt.shouldScroll(true, 0, 1544, true, 3000)
                || attempt.retryLogout(5000, true)) throw new AssertionError("Re-entered at top after logout");
        attempt.scrolled(3000);
        if (attempt.shouldScroll(true, 0, 1544, true, 6000)) throw new AssertionError("Repeated recovery");
        MyNavigation.SwitchRecovery recovery = new MyNavigation.SwitchRecovery();
        for (int account = 0; account < 3; account++) {
            recovery.reset();
            if (recovery.take(7999, false, false) || recovery.take(8000, true, false)
                    || recovery.take(9000, false, true))
                throw new AssertionError("Do not restart an active login or verification");
            if (!recovery.take(9000, false, false) || recovery.take(35000, false, false))
                throw new AssertionError("Recover a stuck transition just once per account");
        }
        if (!MyNavigation.logoutTarget(518, 626, 720, 1552, 698)
                || !MyNavigation.logoutTarget(510, 674, 720, 1552, 698)
                || MyNavigation.logoutTarget(510, 675, 720, 1552, 698)
                || MyNavigation.logoutTarget(510, 698, 720, 1552, 698)
                || MyNavigation.logoutTarget(510, 1400, 720, 1552, 0))
            throw new AssertionError("Reject employee row and navigation bar");
        if (!MyNavigation.measuredFooter(534, 685, 720, 1544)
                || !MyNavigation.measuredFooter(518, 626, 720, 1544)
                || MyNavigation.measuredFooter(518, 920, 720, 1544)
                || MyNavigation.measuredFooter(534, 685, 1080, 2400))
            throw new AssertionError("Only correct the measured footer layout");
        if (MyNavigation.reopenLogin(899, false, false, false)
                || !MyNavigation.reopenLogin(900, false, false, false)
                || MyNavigation.reopenLogin(2500, true, false, false)
                || MyNavigation.reopenLogin(2500, false, true, false)
                || MyNavigation.reopenLogin(2500, false, false, true)) throw new AssertionError("Lost login form");
        AttendanceStatus.ButtonPosition position = new AttendanceStatus.ButtonPosition(600);
        if (position.stable(500, 820, 0) || position.stable(500, 600, 200)
                || position.stable(500, 600, 799) || !position.stable(500, 601, 800)
                || position.stable(510, 600, 900)) throw new AssertionError("Moving logout button");
        position.reset();
        if (position.stable(510, 600, 800)) throw new AssertionError("Stale logout button");
        MyNavigation.ReturnPath path = new MyNavigation.ReturnPath();
        for (int account = 0; account < 2; account++) {
            path.reset();
            if (path.next(100, false, false) != MyNavigation.Action.BACK) throw new AssertionError("First Back");
            path.sendBack(50, () -> false, () -> false);
            if (path.next(80, false, false) != MyNavigation.Action.BACK) throw new AssertionError("Rejected");
            boolean buttonWorks = account == 0;
            int[] calls = {0, 0};
            for (int i = 0; i < 3; i++) {
                path.sendBack(100, () -> { calls[0]++; return buttonWorks; },
                        () -> { calls[1]++; return true; });
            }
            if (calls[0] != 1 || calls[1] != (buttonWorks ? 0 : 1)) throw new AssertionError("Duplicate Back");
            for (int ms : new int[]{500, 900, 1300, 3100, 9000}) {
                if (path.next(ms, false, false) != MyNavigation.Action.WAIT) throw new AssertionError("Repeated Back");
            }
            if (path.next(500, false, true) != MyNavigation.Action.WAIT
                    || path.next(3100, false, true) != MyNavigation.Action.MY_TAB
                    || path.next(3500, true, true) != MyNavigation.Action.LOGOUT) throw new AssertionError("Return");
        }
        path.reset();
        if (path.next(100, true, false) != MyNavigation.Action.LOGOUT
                || path.next(100, false, true) != MyNavigation.Action.MY_TAB) throw new AssertionError("Already returned");
        path.myTapped();
        if (path.next(3000, false, false) != MyNavigation.Action.WAIT
                || path.next(4000, false, true) != MyNavigation.Action.WAIT
                || path.next(4100, true, false) != MyNavigation.Action.LOGOUT) throw new AssertionError("Tab recovery");
        if (!MyNavigation.pageEvent("마이페이지") || !MyNavigation.pageEvent("멤버시네요")
                || !MyNavigation.pageEvent("오늘 출석") || MyNavigation.pageEvent("추천상품"))
            throw new AssertionError("Wake the login poll only on relevant changes");
        if (!MyNavigation.confirmButton(true, true, 511, 896, 720, 1544)
                || MyNavigation.confirmButton(false, true, 511, 896, 720, 1544)
                || MyNavigation.confirmButton(true, false, 511, 896, 720, 1544)
                || MyNavigation.confirmButton(true, true, 211, 896, 720, 1544)
                || MyNavigation.confirmButton(true, true, 511, 1440, 720, 1544))
            throw new AssertionError("Confirmation window and geometry");
        if (!MyNavigation.isLogoutPrompt("알림 로그 아웃 하시겠습니까?")
                || MyNavigation.isLogoutPrompt("로그인 하시겠습니까?")
                || MyNavigation.isLogoutPrompt("로그아웃")) throw new AssertionError("Logout prompt");
        if (!MyNavigation.isLoginPrompt("로그인이 필요한 서비스입니다. 로그인 하시겠습니까?", false)
                || !MyNavigation.isLoginPrompt("알림 로그인 이 필요합니다.\n로그인 하시겠습니까?", true)
                || !MyNavigation.isLoginPrompt("로그인\u00a0하시겠습니까?", true)
                || MyNavigation.isLoginPrompt("로그인하시겠습니까?", false)
                || MyNavigation.isLoginPrompt("로그아웃 하시겠습니까?", true)
                || MyNavigation.isLoginPrompt("로그인 오류", true)) throw new AssertionError("Login prompt");
        if (MyNavigation.inspectUnknownAccount(0, 5000)
                || MyNavigation.inspectUnknownAccount(100, 2599)
                || !MyNavigation.inspectUnknownAccount(100, 2600)) throw new AssertionError("Delayed login");
        if (MyNavigation.startupAccountKnown(false, false, false)
                || !MyNavigation.startupAccountKnown(true, false, false)
                || !MyNavigation.startupAccountKnown(false, true, false)
                || !MyNavigation.startupAccountKnown(false, false, true)) throw new AssertionError("Startup state");
        if (!MyNavigation.isGuestEntry("로그인 / 회원가입")
                || !MyNavigation.isGuestEntry("로그인/회원가입")
                || MyNavigation.isGuestEntry("간편회원가입")
                || MyNavigation.isGuestEntry("로그인 유지")) throw new AssertionError("Guest entry");
        for (String label : new String[]{"마이페이지", "마이 페이지", " 마이 ", "My", "MY", "마이 버튼", "마이페이지 탭", "MY버튼"}) {
            if (!MyNavigation.isMyTabLabel(label)) throw new AssertionError(label);
        }
        for (String label : new String[]{null, "마이 쿠폰", "마이페이지로 가기", "로그인", "닫기"}) {
            if (MyNavigation.isMyTabLabel(label)) throw new AssertionError(label);
        }
        System.out.println("My navigation checks passed");
    }
}
