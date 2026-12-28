package com.codex.innisfreeattendance;

final class AttendanceStatus {
    static final int SCROLL_MS = 260;
    static final int SCROLL_WAIT_MS = SCROLL_MS + 120;
    private static final float MIN_VISIBLE_HEIGHT = .025f;
    private static final float FIXED_BAR_MARGIN = .14f;

    static final class ButtonPosition {
        private final long delay;
        ButtonPosition(long delay) { this.delay = delay; }
        private int x, y;
        private long since = -1;

        void reset() { since = -1; }

        boolean stable(int centerX, int centerY, long now) {
            if (since < 0 || Math.abs(centerX - x) > 2 || Math.abs(centerY - y) > 2) {
                x = centerX;
                y = centerY;
                since = now;
                return false;
            }
            return now - since >= delay;
        }
    }

    static boolean readyToTap(int previousY, int y, int height, int attempts, long elapsed) {
        return previousY > 0 && Math.abs(previousY - y) <= height / 500
                && (attempts == 0 || attempts == 1 && elapsed >= 1800
                || attempts == 2 && elapsed >= 8000);
    }

    static boolean canTap(int centerY, int visibleHeight, int screenHeight) {
        // The WebView also reports clipped controls behind the fixed header and footer.
        return visibleHeight >= screenHeight * MIN_VISIBLE_HEIGHT
                && inContentArea(centerY, screenHeight);
    }

    static boolean canClickControl(int centerY, int visibleHeight, int screenHeight) {
        return visibleHeight > 0 && visibleHeight <= screenHeight / 5
                && inContentArea(centerY, screenHeight);
    }

    private static boolean inContentArea(int centerY, int screenHeight) {
        return centerY > screenHeight * FIXED_BAR_MARGIN
                && centerY < screenHeight * (1 - FIXED_BAR_MARGIN);
    }

    private static final java.util.regex.Pattern BANNER = java.util.regex.Pattern.compile(
            "(?:오늘|지금)?출석(?:체크)?하셨어요[?？]?(?:버튼|링크)?");

    static boolean isAttendanceBanner(CharSequence label) {
        if (label == null) return false;
        String compact = label.toString().replaceAll("[\\s\\p{Z}\\u200B]+", "");
        return BANNER.matcher(compact).matches();
    }

    static final class BannerRetry {
        private long retryAt;

        void start(long now) { retryAt = now + 1800; }
        void clear() { retryAt = 0; }
        boolean pending() { return retryAt != 0; }

        boolean take(long now) {
            if (retryAt <= 0 || now < retryAt) return false;
            retryAt = -1; // Still on My Page, but the single retry has been consumed.
            return true;
        }
    }

    static boolean isAttendanceButtonLabel(CharSequence label) {
        return label != null && label.toString().replaceAll("[\\s\\p{Z}]+", "").equals("출석체크");
    }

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
