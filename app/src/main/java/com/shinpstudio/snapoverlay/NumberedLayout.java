package com.shinpstudio.snapoverlay;

/** Size a vertical sheet without stretching captures or exceeding its pixel budget. */
public final class NumberedLayout {
    public static final int LIMIT = 12;
    public static final int WIDTH = 720;
    public static final int HEADER = 40;
    public static final int PAD = 16;
    public static final int MAX_HEIGHT = 11000;
    public final int[] widths, heights;
    public final int height;

    public NumberedLayout(int[] sourceWidths, int[] sourceHeights) {
        int count = sourceWidths.length;
        if (count < 1 || count > LIMIT || sourceHeights.length != count) {
            throw new IllegalArgumentException("Invalid screenshot count");
        }
        widths = new int[count];
        heights = new int[count];
        int chrome = PAD * 2 + HEADER * count;
        double sum = 0;
        double[] natural = new double[count];
        for (int i = 0; i < count; i++) {
            if (sourceWidths[i] < 1 || sourceHeights[i] < 1) {
                throw new IllegalArgumentException("Invalid screenshot size");
            }
            natural[i] = (WIDTH - 2 * PAD) * (double) sourceHeights[i] / sourceWidths[i];
            sum += natural[i];
        }
        // Reserve one pixel per image so even extreme mixed aspect ratios stay in budget.
        double scale = Math.min(1d, (MAX_HEIGHT - chrome - count) / sum);
        int total = chrome;
        for (int i = 0; i < count; i++) {
            widths[i] = Math.max(1, (int) ((WIDTH - 2 * PAD) * scale));
            heights[i] = Math.max(1, (int) (natural[i] * scale));
            total += heights[i];
        }
        height = total;
    }
}
