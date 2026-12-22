package com.codex.innisfreeattendance;

final class MyNavigation {
    private MyNavigation() {}

    static boolean isMyTabLabel(CharSequence label) {
        if (label == null) return false;
        String compact = label.toString().replaceAll("[\\s\\p{Z}]+", "");
        return compact.equals("마이페이지") || compact.equals("마이") || compact.equalsIgnoreCase("MY");
    }
}
