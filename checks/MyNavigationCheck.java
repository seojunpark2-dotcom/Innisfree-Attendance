package com.codex.innisfreeattendance;

class MyNavigationCheck {
    public static void main(String[] args) {
        for (String label : new String[]{"마이페이지", "마이 페이지", " 마이 ", "My", "MY"}) {
            if (!MyNavigation.isMyTabLabel(label)) throw new AssertionError(label);
        }
        for (String label : new String[]{null, "마이 쿠폰", "마이페이지로 가기", "로그인", "닫기"}) {
            if (MyNavigation.isMyTabLabel(label)) throw new AssertionError(label);
        }
        System.out.println("My tab labels: 10 cases passed");
    }
}
