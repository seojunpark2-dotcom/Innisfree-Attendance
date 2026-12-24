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

    static boolean requiresLoginIntervention(CharSequence label) {
        if (label == null) return false;
        String text = label.toString().replaceAll("[\\s\\p{Z}]+", "");
        return text.contains("로봇이아닙니다") || text.contains("추가인증이필요")
                || text.contains("보안문자를입력") || text.contains("인증번호를입력")
                || text.equals("본인인증") || text.contains("비밀번호가일치하지않")
                || text.contains("아이디또는비밀번호가일치하지않");
    }

    static boolean isAlreadyCheckedLabel(CharSequence label) {
        if (label == null) return false;
        String compact = label.toString().replaceAll("[\\s\\p{Z}]+", "");
        String normalized = compact.replace('！', '!');
        return normalized.equals("체크완료!") || normalized.equals("체크완료!내일또만나요!");
    }

    static Result confirmed(boolean submitted, boolean completionDialog, boolean completeButton,
                            boolean alreadyDialog) {
        if (alreadyDialog) return Result.ALREADY;
        if (completionDialog || completeButton) return submitted ? Result.NEW : Result.ALREADY;
        return null;
    }
}
