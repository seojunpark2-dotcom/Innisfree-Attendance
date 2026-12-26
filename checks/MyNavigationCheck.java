package com.codex.innisfreeattendance;

class MyNavigationCheck {
    public static void main(String[] args) {
        if (MyNavigation.retryLogout(900, true, false)
                || MyNavigation.retryLogout(2600, true, true)
                || MyNavigation.retryLogout(2600, false, false)
                || !MyNavigation.retryLogout(2600, true, false)) throw new AssertionError("Logout retry");
        if (!MyNavigation.isGuestEntry("로그인 / 회원가입")
                || !MyNavigation.isGuestEntry("로그인/회원가입")
                || MyNavigation.isGuestEntry("간편회원가입")
                || MyNavigation.isGuestEntry("로그인 유지")) throw new AssertionError("Guest entry");
        for (String label : new String[]{"마이페이지", "마이 페이지", " 마이 ", "My", "MY"}) {
            if (!MyNavigation.isMyTabLabel(label)) throw new AssertionError(label);
        }
        for (String label : new String[]{null, "마이 쿠폰", "마이페이지로 가기", "로그인", "닫기"}) {
            if (MyNavigation.isMyTabLabel(label)) throw new AssertionError(label);
        }
        System.out.println("My tab labels: 10 cases passed");
    }
}
