package com.codex.innisfreeattendance;

final class AttendanceStatus {
    enum Result {
        NEW("출석 완료", true),
        ALREADY("이미 출석", true),
        FAILED("실패", false);

        final String label;
        final boolean verified;

        Result(String label, boolean verified) {
            this.label = label;
            this.verified = verified;
        }
    }

    private AttendanceStatus() {}

    static boolean isAlreadyCheckedLabel(CharSequence label) {
        if (label == null) return false;
        String compact = label.toString().replaceAll("[\\s\\p{Z}]+", "");
        return compact.equals("체크완료!") || compact.equals("체크완료！");
    }

    static Result confirmed(boolean submitted, boolean completionDialog, boolean completeButton,
                            boolean alreadyDialog) {
        if (alreadyDialog) return Result.ALREADY;
        if (completionDialog || completeButton) return submitted ? Result.NEW : Result.ALREADY;
        return null;
    }
}
