package devlogs_api.service;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Decodes every pixel of an image, so that truncated or broken files are refused. */
final class ImageDecoder {

    /** A small file can declare a huge image, so this is checked before decoding. */
    static final long MAX_PIXELS = 25_000_000;

    static {
        // Makes the WebP plugin visible when running from a packaged jar.
        ImageIO.scanForPlugins();
    }

    record Dimensions(int width, int height) {}

    static class InvalidImageException extends Exception {
        InvalidImageException(String message) {
            super(message);
        }
    }

    private ImageDecoder() {
    }

    static Dimensions decode(ImageType type, byte[] data) throws InvalidImageException {
        var readers = ImageIO.getImageReadersByMIMEType(type.contentType);
        if (!readers.hasNext()) {
            throw new IllegalStateException("No image reader for " + type.contentType);
        }
        ImageReader reader = readers.next();

        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            // Some decoders only warn about a truncated file, so warnings are failures.
            List<String> warnings = new ArrayList<>();
            reader.addIIOReadWarningListener((source, warning) -> warnings.add(warning));
            reader.setInput(input);

            int width = reader.getWidth(0);
            int height = reader.getHeight(0);
            if (width <= 0 || height <= 0 || (long) width * height > MAX_PIXELS) {
                throw new InvalidImageException("Image must not be larger than 25 megapixels");
            }

            reader.read(0);
            if (!warnings.isEmpty()) {
                throw new InvalidImageException("The image is corrupt");
            }
            return new Dimensions(width, height);
        } catch (IOException | RuntimeException e) {
            // Decoders also report malformed input with unchecked exceptions.
            throw new InvalidImageException("The image is corrupt or uses an unsupported encoding");
        } finally {
            reader.dispose();
        }
    }
}
