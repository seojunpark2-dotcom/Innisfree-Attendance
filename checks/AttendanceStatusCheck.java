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
        for (String label : new String[]{"체크 완료!", "체크\n완료！", " 체크 완료 ! "}) {
            if (!AttendanceStatus.isAlreadyCheckedLabel(label)
                    || AttendanceStatus.confirmed(false, false, false,
                    AttendanceStatus.isAlreadyCheckedLabel(label)) != AttendanceStatus.Result.ALREADY) {
                throw new AssertionError("Expected already checked: " + label);
            }
        }
        for (String label : new String[]{null, "체크 완료", "체크 완료! 혜택 안내", "출석체크"}) {
            if (AttendanceStatus.isAlreadyCheckedLabel(label)) {
                throw new AssertionError("Unexpected already checked: " + label);
            }
        }
        System.out.println("Already checked label: 7 cases passed");
    }
}
