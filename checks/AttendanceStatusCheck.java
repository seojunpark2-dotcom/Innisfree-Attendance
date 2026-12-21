package com.codex.innisfreeattendance;

class AttendanceStatusCheck {
    public static void main(String[] args) {
        for (int mask = 0; mask < 16; mask++) {
            boolean submitted = (mask & 1) != 0;
            boolean popup = (mask & 2) != 0;
            boolean button = (mask & 4) != 0;
            boolean already = (mask & 8) != 0;
            AttendanceStatus.Result expected = null;
            if (already || !submitted && (popup || button)) {
                expected = AttendanceStatus.Result.ALREADY;
            } else if (submitted && (popup || button)) {
                expected = AttendanceStatus.Result.NEW;
            }
            AttendanceStatus.Result actual = AttendanceStatus.confirmed(submitted, popup, button, already);
            if (actual != expected) {
                throw new AssertionError("Case " + mask + " expected " + expected + " but got " + actual);
            }
        }
        System.out.println("Attendance confirmation matrix: 16 cases passed");
    }
}
