package com.uit.petrescueapi.infrastructure.image;

import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

import static org.assertj.core.api.Assertions.assertThat;

class DHashTest {

    private static BufferedImage bands(int w, int h, int brighter) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < w; x++) {
            for (int y = 0; y < h; y++) {
                int v = (int) (127 + 100 * Math.sin((x * 9.0 / w + y * 5.0 / h) * Math.PI));
                v = Math.max(0, Math.min(255, v + brighter));
                img.setRGB(x, y, new Color(v, v, Math.max(0, v - 30)).getRGB());
            }
        }
        return img;
    }

    private static BufferedImage checks(int w, int h) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < w; x++) {
            for (int y = 0; y < h; y++) {
                int v = ((x / 50) + (y / 37)) % 2 == 0 ? 230 : 20;
                img.setRGB(x, y, new Color(v, 255 - v, v / 2).getRGB());
            }
        }
        return img;
    }

    @Test
    void theSamePhotoResizedAndBrightenedStaysClose() {
        long original = DHash.of(bands(640, 480, 0));
        long copy = DHash.of(bands(320, 240, 15));
        assertThat(DHash.distance(original, copy)).isLessThanOrEqualTo(com.uit.petrescueapi.application.port.out.ImageReusePort.MAX_DISTANCE);
    }

    @Test
    void aSmallCropStaysClose() {
        BufferedImage full = bands(640, 480, 0);
        BufferedImage cropped = full.getSubimage(12, 9, 616, 462);
        assertThat(DHash.distance(DHash.of(full), DHash.of(cropped))).isLessThanOrEqualTo(10);
    }

    @Test
    void differentPhotosAreFarApart() {
        assertThat(DHash.distance(DHash.of(bands(640, 480, 0)), DHash.of(checks(400, 400))))
                .isGreaterThan(com.uit.petrescueapi.application.port.out.ImageReusePort.MAX_DISTANCE * 2);
    }

    @Test
    void distanceCountsDifferentBits() {
        assertThat(DHash.distance(0b1011L, 0b0001L)).isEqualTo(2);
        assertThat(DHash.distance(-1L, 0L)).isEqualTo(64);
    }

    @Test
    void thumbnailsAreAskedFromKnownHosts() {
        assertThat(PhotoDownloader.small("https://res.cloudinary.com/demo/image/upload/v1/pets/a.jpg"))
                .isEqualTo("https://res.cloudinary.com/demo/image/upload/w_90,h_80,c_scale,f_jpg/v1/pets/a.jpg");
        assertThat(PhotoDownloader.small("https://images.unsplash.com/photo-1?w=1200&q=80&auto=format&fit=crop"))
                .isEqualTo("https://images.unsplash.com/photo-1?w=90&q=80&auto=format&fit=crop&fm=jpg");
        assertThat(PhotoDownloader.small("https://example.org/a.png")).isEqualTo("https://example.org/a.png");
        // keep Graphics2D import used by other helpers in this package honest
        Graphics2D g = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB).createGraphics();
        g.dispose();
    }
}
