package com.uit.petrescueapi.infrastructure.image;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;

/**
 * Fetches a small copy of a photo for hashing. Cloudinary and Unsplash are asked for a ~90 px JPEG,
 * so hashing costs a few kilobytes per photo; other hosts are read as they are, up to {@link #MAX_BYTES}.
 */
@Slf4j
@Component
public class PhotoDownloader {

    static final int MAX_BYTES = 8 * 1024 * 1024;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public Optional<BufferedImage> fetch(String url) {
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
            return Optional.empty();
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(small(url))).timeout(Duration.ofSeconds(10)).GET().build();
            HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream body = response.body()) {
                if (response.statusCode() != 200) {
                    log.debug("Photo {} answered {}", url, response.statusCode());
                    return Optional.empty();
                }
                byte[] bytes = body.readNBytes(MAX_BYTES + 1);
                if (bytes.length > MAX_BYTES) {
                    return Optional.empty();
                }
                return Optional.ofNullable(ImageIO.read(new ByteArrayInputStream(bytes)));
            }
        } catch (IOException | IllegalArgumentException e) {
            log.debug("Photo {} could not be read: {}", url, e.getMessage());
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    /** The CDN's own resize, so only a thumbnail travels. */
    static String small(String url) {
        if (url.contains("res.cloudinary.com/") && url.contains("/upload/")) {
            return url.replaceFirst("/upload/", "/upload/w_90,h_80,c_scale,f_jpg/");
        }
        if (url.contains("images.unsplash.com/")) {
            String resized = url.replaceAll("([?&])w=\\d+", "$1w=90");
            return resized.contains("fm=") ? resized : resized + (resized.contains("?") ? "&" : "?") + "fm=jpg";
        }
        return url;
    }
}
