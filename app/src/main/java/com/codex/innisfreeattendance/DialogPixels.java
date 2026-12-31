package com.codex.innisfreeattendance;

/** Only the measured 720 x 1544 layout. A mismatch leaves text detection in charge. */
final class DialogPixels {
    interface Pixel { int rgb(int x, int y); }

    // Occupied 5x5 cells in four horizontal strips of each prompt line.
    private static final long[] LOGIN = {
            0x1f3f26d1eef3ffeeL, 0x333f77f9eaf37f0fL, 0x1fee17f96ef3f50eL, 0x511ef540fff21dffL,
            0x00001fd2fea7bfeeL, 0x00001bd3fbb7bf0fL, 0x00000adfeaf7b50eL, 0x00000a11ff841dffL};
    private static final long[] LOGOUT = {
            0x0001fe5dfaf25feeL, 0x00017a7ffab3fb0fL, 0x0001ffdddff3df0eL, 0x0001e21df88195ffL};

    static int center(boolean logout) { return logout ? 877 : 896; }

    static boolean preferPrompt(long now, long started, long nextCheck) {
        // A failed capture backs off for 1200 ms. Fall through to accessibility immediately.
        return started >= 0 && now - started < 900 && nextCheck > 0 && nextCheck - now <= 225;
    }

    static boolean matches(Pixel frame, boolean logout) {
        int cy = center(logout);
        for (int dy = -35; dy <= 35; dy += 35) {
            if ((frame.rgb(110, cy + dy) & 0xffffff) > 0x101010
                    || !green(frame.rgb(410, cy + dy)) || !green(frame.rgb(610, cy + dy))) return false;
        }
        if ((frame.rgb(600, cy - 100) & 255) < 245) return false;
        long[] expected = logout ? LOGOUT : LOGIN;
        for (int row = 0; row < expected.length; row++) {
            int y = (logout ? 745 : row < 4 ? 726 : 764) - 9 + row % 4 * 5;
            long mask = 0;
            for (int k = 0; k < 64; k++) {
                int count = 0;
                for (int x = 94 + k * 5; x < 99 + k * 5; x++)
                    for (int r = y; r < y + 5; r++)
                        if ((frame.rgb(x, r) & 255) < 190) count++;
                if (count >= 4) mask |= 1L << k;
            }
            if (Long.bitCount(mask ^ expected[row]) > 7) return false;
        }
        return true;
    }

    private static boolean green(int rgb) {
        int g = (rgb >> 8) & 255, b = rgb & 255;
        return ((rgb >> 16) & 255) < 20 && g >= 160 && g <= 210 && b >= 90 && b <= 155;
    }
}
