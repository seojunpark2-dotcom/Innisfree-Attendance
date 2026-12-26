package com.codex.innisfreeattendance;

final class MyNavigation {
    private MyNavigation() {}

    static boolean isLoginPrompt(String text, boolean hasConfirm) {
        String compact = text.replaceAll("[\\s\\p{Z}]+", "");
        return compact.contains("로그인하시겠습니까")
                && (hasConfirm || compact.contains("로그인이필요한서비스입니다"));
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
        return compact.equals("마이페이지") || compact.equals("마이") || compact.equalsIgnoreCase("MY");
    }
}
