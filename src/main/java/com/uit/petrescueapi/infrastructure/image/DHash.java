package com.uit.petrescueapi.infrastructure.image;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

/**
 * Difference hash (dHash): shrink the photo to 9×8 grey pixels and record, for each row, whether
 * each pixel is brighter than the next one. 64 bits that survive resizing, recompression, small
 * crops and colour changes; two photos are "the same" when few bits differ (Hamming distance).
 */
public final class DHash {

    private DHash() {
    }

    public static long of(BufferedImage image) {
        BufferedImage small = new BufferedImage(9, 8, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = small.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(image, 0, 0, 9, 8, null);
        g.dispose();

        long hash = 0;
        var raster = small.getRaster();
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                hash <<= 1;
                if (raster.getSample(x, y, 0) > raster.getSample(x + 1, y, 0)) {
                    hash |= 1;
                }
            }
        }
        return hash;
    }

    public static int distance(long a, long b) {
        return Long.bitCount(a ^ b);
    }
}
