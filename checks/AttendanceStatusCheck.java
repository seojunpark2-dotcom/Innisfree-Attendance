package com.codex.innisfreeattendance;

class AttendanceStatusCheck {
    public static void main(String[] args) {
        if (AttendanceStatus.readyToTap(0, 2151, 3120, 0, 0)
                || AttendanceStatus.readyToTap(2251, 2151, 3120, 0, 0)
                || !AttendanceStatus.readyToTap(2152, 2151, 3120, 0, 0)
                || AttendanceStatus.readyToTap(2151, 2151, 3120, 1, 500)
                || !AttendanceStatus.readyToTap(2151, 2151, 3120, 1, 2000)
                || AttendanceStatus.readyToTap(2151, 2151, 3120, 2, 5000)) {
            throw new AssertionError("Tap only a stationary button, with at most one retry");
        }
        if (!AttendanceStatus.canTap(2151, 196, 3120)
                || AttendanceStatus.canTap(149, 0, 3120)
                || AttendanceStatus.canTap(2850, 196, 3120)
                || AttendanceStatus.canTap(2151, 20, 3120)
                || AttendanceStatus.SCROLL_WAIT_MS <= AttendanceStatus.SCROLL_MS
                || AttendanceStatus.SCROLL_WAIT_MS > 400) {
            throw new AssertionError("Attendance button visibility or scroll timing");
        }
        if (!AttendanceStatus.canClickControl(2151, 20, 3120)
                || AttendanceStatus.canClickControl(2151, 0, 3120)
                || AttendanceStatus.canClickControl(2151, 780, 3120)
                || AttendanceStatus.canClickControl(149, 196, 3120)) {
            throw new AssertionError("Accept short controls while rejecting containers and fixed bars");
        }
        for (String label : new String[]{"출석체크", "출석 체크", " 출석\n체크 ", "출석\u00a0체크"}) {
            if (!AttendanceStatus.isAttendanceButtonLabel(label)) throw new AssertionError(label);
        }
        for (String label : new String[]{null, "출석체크 완료", "오늘 출석 체크 하셨어요?", "출석 이벤트"}) {
            if (AttendanceStatus.isAttendanceButtonLabel(label)) throw new AssertionError(label);
        }
        System.out.println("Attendance button labels, bounds, and tap timing passed");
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
        for (String label : new String[]{"체크 완료!", "체크\n완료！", " 체크 완료 ! ",
                "체크 완료! 내일 또 만나요!", "체크 완료！\n내일 또 만나요！"}) {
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
        System.out.println("Already checked label: 9 cases passed");
        for (String label : new String[]{"로봇이 아닙니다", "인증번호를 입력해 주세요", "비밀번호가 일치하지 않습니다"}) {
            if (!AttendanceStatus.requiresLoginIntervention(label)) throw new AssertionError(label);
        }
        for (String label : new String[]{"비밀번호를 확인해 주세요", "인증번호", "본인인증 안내", "로그인 정보를 확인 중"}) {
            if (AttendanceStatus.requiresLoginIntervention(label)) throw new AssertionError(label);
        }
        System.out.println("Login intervention labels: 7 cases passed");
    }
}
