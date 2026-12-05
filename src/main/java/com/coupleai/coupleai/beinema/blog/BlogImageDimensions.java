package com.coupleai.coupleai.beinema.blog;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Intrinsic sizes for the blog's own inline pictures, used to reserve space before they load. */
@Component
public class BlogImageDimensions {
    private static final Pattern PICTURE = Pattern.compile("!\\[[^\\]]*\\]\\((/uploads/blog/[^)\\s]+)\\)");
    private final Path blogRoot;

    public record Size(int width, int height) {
    }

    public BlogImageDimensions(@Value("${beinema.upload.dir:uploads}") String uploadDir) {
        blogRoot = Path.of(uploadDir).toAbsolutePath().normalize().resolve("blog");
    }

    public Map<String, Size> inMarkdown(String markdown) {
        if (markdown == null || markdown.isBlank()) return Map.of();
        Map<String, Size> sizes = new LinkedHashMap<>();
        Matcher picture = PICTURE.matcher(markdown);
        while (picture.find()) {
            String publicPath = picture.group(1);
            sizes.computeIfAbsent(publicPath, this::read);
        }
        sizes.values().removeIf(size -> size == null);
        return sizes;
    }

    private Size read(String publicPath) {
        Path file = blogRoot.resolve(publicPath.substring("/uploads/blog/".length())).normalize();
        if (!file.startsWith(blogRoot) || !Files.isRegularFile(file)) return null;
        try {
            if (publicPath.toLowerCase().endsWith(".webp")) return webp(file);
            try (ImageInputStream input = ImageIO.createImageInputStream(file.toFile())) {
                if (input == null) return null;
                var readers = ImageIO.getImageReaders(input);
                if (!readers.hasNext()) return null;
                ImageReader reader = readers.next();
                try {
                    reader.setInput(input);
                    return valid(reader.getWidth(0), reader.getHeight(0));
                } finally {
                    reader.dispose();
                }
            }
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }

    private static Size webp(Path file) throws IOException {
        byte[] head = new byte[30];
        int read;
        try (InputStream input = Files.newInputStream(file)) {
            read = input.readNBytes(head, 0, head.length);
        }
        if (read < 25 || !ascii(head, 0, "RIFF") || !ascii(head, 8, "WEBP")) return null;
        if (ascii(head, 12, "VP8X")) {
            if (read < 30) return null;
            return valid(le24(head, 24) + 1, le24(head, 27) + 1);
        }
        if (ascii(head, 12, "VP8 ")) {
            if (read < 30) return null;
            return valid(le16(head, 26) & 0x3fff, le16(head, 28) & 0x3fff);
        }
        if (ascii(head, 12, "VP8L")) {
            int bits = (head[21] & 0xff) | (head[22] & 0xff) << 8 | (head[23] & 0xff) << 16 | (head[24] & 0xff) << 24;
            return valid((bits & 0x3fff) + 1, ((bits >>> 14) & 0x3fff) + 1);
        }
        return null;
    }

    private static boolean ascii(byte[] bytes, int at, String value) {
        for (int i = 0; i < value.length(); i++) if (bytes[at + i] != value.charAt(i)) return false;
        return true;
    }

    private static int le16(byte[] bytes, int at) {
        return (bytes[at] & 0xff) | (bytes[at + 1] & 0xff) << 8;
    }

    private static int le24(byte[] bytes, int at) {
        return le16(bytes, at) | (bytes[at + 2] & 0xff) << 16;
    }

    private static Size valid(int width, int height) {
        return width > 0 && height > 0 && width <= 20000 && height <= 20000 ? new Size(width, height) : null;
    }
}
