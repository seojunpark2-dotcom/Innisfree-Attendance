package com.codex.innisfreeattendance;

import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

class DialogPixelsCheck {
    public static void main(String[] files) throws Exception {
        if (!DialogPixels.preferPrompt(300, 200, 525)
                || DialogPixels.preferPrompt(300, 200, 526)
                || !DialogPixels.preferPrompt(640, 200, 480)
                || DialogPixels.preferPrompt(1100, 200, 1000)
                || DialogPixels.preferPrompt(100, -1, 250)
                || DialogPixels.preferPrompt(300, 200, 0)
                || DialogPixels.preferPrompt(300, 200, 1500))
            throw new AssertionError("Short prompt scan only while window capture is available");
        if (DialogPixels.matches((x,y) -> 0xffffff, false)
                || DialogPixels.matches((x,y) -> 0, true)) throw new AssertionError("Blank");
        for (int i = 0; i < files.length; i++) {
            BufferedImage frame = ImageIO.read(new File(files[i]));
            if (DialogPixels.matches(frame::getRGB, false) != (i == 0)
                    || DialogPixels.matches(frame::getRGB, true) != (i == 1))
                throw new AssertionError(files[i]);
        }
        System.out.println("Dialog checks passed, device samples: " + files.length);
    }
}
