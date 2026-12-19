package devlogs_api.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class ImageDecoderTest {

    @ParameterizedTest
    @EnumSource(ImageType.class)
    void acceptsACompleteImage(ImageType type) throws Exception {
        assertEquals(new ImageDecoder.Dimensions(64, 48), ImageDecoder.decode(type, sample(type)));
    }

    @ParameterizedTest
    @EnumSource(ImageType.class)
    void rejectsATruncatedImage(ImageType type) throws Exception {
        byte[] image = sample(type);
        // Cut both in the middle and just before the end.
        for (int length : new int[] {image.length / 2, image.length - 20}) {
            byte[] truncated = Arrays.copyOf(image, length);
            assertThrows(ImageDecoder.InvalidImageException.class,
                    () -> ImageDecoder.decode(type, truncated), type + " cut to " + length);
        }
    }

    @Test
    void rejectsTooManyPixels() {
        byte[] huge = encode("png", 5001, 5000);

        var error = assertThrows(ImageDecoder.InvalidImageException.class,
                () -> ImageDecoder.decode(ImageType.PNG, huge));

        assertTrue(error.getMessage().contains("megapixels"));
    }

    /** Random pixels, so that the file is large enough to cut into. */
    static byte[] encode(String format, int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Random random = new Random(1);
        for (int y = 0; y < Math.min(height, 100); y++) {
            for (int x = 0; x < Math.min(width, 100); x++) {
                image.setRGB(x, y, random.nextInt());
            }
        }
        try (var output = new ByteArrayOutputStream()) {
            assertTrue(ImageIO.write(image, format, output));
            return output.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static byte[] sample(ImageType type) throws IOException {
        if (type != ImageType.WEBP) {
            return encode(type == ImageType.JPEG ? "jpg" : "png", 64, 48);
        }
        // Java cannot write WebP, so this one is a fixture.
        try (var file = ImageDecoderTest.class.getResourceAsStream("/images/sample.webp")) {
            return file.readAllBytes();
        }
    }
}
