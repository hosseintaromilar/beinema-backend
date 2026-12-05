package com.coupleai.coupleai.beinema.blog;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class BlogImageDimensionsTest {
    @TempDir Path uploads;

    @Test
    void readsRealPngAndWebpHeaderWithoutDecodingTheWebp() throws Exception {
        Path blog = Files.createDirectory(uploads.resolve("blog"));
        ImageIO.write(new BufferedImage(1448, 1086, BufferedImage.TYPE_INT_RGB), "png", blog.resolve("one.png").toFile());
        byte[] webp = new byte[30];
        System.arraycopy("RIFF".getBytes(), 0, webp, 0, 4);
        System.arraycopy("WEBPVP8X".getBytes(), 0, webp, 8, 8);
        webp[24] = (byte) 175; // width 1200, stored as width - 1
        webp[25] = 4;
        webp[27] = (byte) 139; // height 652, stored as height - 1
        webp[28] = 2;
        Files.write(blog.resolve("two.webp"), webp);

        var sizes = new BlogImageDimensions(uploads.toString()).inMarkdown(
                "![یک](/uploads/blog/one.png)\n![دو](/uploads/blog/two.webp)");
        assertEquals(new BlogImageDimensions.Size(1448, 1086), sizes.get("/uploads/blog/one.png"));
        assertEquals(new BlogImageDimensions.Size(1200, 652), sizes.get("/uploads/blog/two.webp"));
    }

    @Test
    void neverReadsAPathOutsideTheBlogUploadDirectory() throws Exception {
        Files.createDirectory(uploads.resolve("blog"));
        var sizes = new BlogImageDimensions(uploads.toString()).inMarkdown(
                "![bad](/uploads/blog/../secret.png)");
        assertFalse(sizes.containsKey("/uploads/blog/../secret.png"));
    }
}
