package com.functions.wallet;

import com.functions.utils.environment.EnvironmentUtils;
import com.google.cloud.storage.Blob;
import com.google.firebase.cloud.StorageClient;
import java.awt.Color;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import javax.imageio.ImageIO;

record PassPhoto(Blob poster, String background, String foreground, String bannerUrl) {
    static Optional<PassPhoto> find(String organiser) {
        if (organiser == null || organiser.isBlank() || organiser.contains("/")) return Optional.empty();
        try {
            String bucket = EnvironmentUtils.getEnvironment().getProjectName() + ".appspot.com";
            String folder = "users/" + organiser + "/passes/";
            var poster = StorageClient.getInstance().bucket(bucket).get(folder + "poster.png");
            if (poster == null || poster.getMetadata() == null || poster.getSize() > 6_000_000) {
                return Optional.empty();
            }
            var metadata = poster.getMetadata();
            String background = metadata.getOrDefault("background", "");
            String foreground = metadata.getOrDefault("foreground", "");
            if (!background.matches("#[0-9a-f]{6}") || !foreground.matches("#(000000|ffffff)")) {
                return Optional.empty();
            }
            var banner = UUID.fromString(metadata.get("banner"));
            String path = URLEncoder.encode(folder + banner + ".jpg", StandardCharsets.UTF_8);
            return Optional.of(new PassPhoto(poster, background, foreground,
                    "https://firebasestorage.googleapis.com/v0/b/" + bucket + "/o/" + path + "?alt=media"));
        } catch (RuntimeException e) {
            // A storage failure must not prevent ticket downloads.
            return Optional.empty();
        }
    }

    Optional<byte[]> artwork() {
        try {
            byte[] bytes = poster.getContent(Blob.BlobSourceOption.generationMatch());
            try (var input = ImageIO.createImageInputStream(new java.io.ByteArrayInputStream(bytes))) {
                var reader = ImageIO.getImageReadersByFormatName("png").next();
                try {
                    reader.setInput(input);
                    if (reader.getWidth(0) == 1080 && reader.getHeight(0) == 1350) {
                        reader.read(0);
                        return Optional.of(bytes);
                    }
                } finally {
                    reader.dispose();
                }
            }
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
        return Optional.empty();
    }

    static String rgb(String hex) {
        Color color = Color.decode(hex);
        return "rgb(" + color.getRed() + ", " + color.getGreen() + ", " + color.getBlue() + ")";
    }
}
