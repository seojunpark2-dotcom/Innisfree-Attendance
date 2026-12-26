package com.codex.innisfreeattendance;

class MyNavigationCheck {
    public static void main(String[] args) {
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
        if (MyNavigation.retryLogout(900, true, false)
                || MyNavigation.retryLogout(2600, true, true)
                || MyNavigation.retryLogout(2600, false, false)
                || !MyNavigation.retryLogout(2600, true, false)) throw new AssertionError("Logout retry");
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
