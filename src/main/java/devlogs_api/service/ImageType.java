package devlogs_api.service;

import java.util.Arrays;
import java.util.Optional;

/** Accepted image formats, recognised by their leading bytes. SVG is excluded on purpose. */
enum ImageType {

    JPEG("image/jpeg", "jpg") {
        @Override
        boolean matches(byte[] header) {
            return hasBytes(header, 0, 0xFF, 0xD8, 0xFF);
        }
    },
    PNG("image/png", "png") {
        @Override
        boolean matches(byte[] header) {
            return hasBytes(header, 0, 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n');
        }
    },
    WEBP("image/webp", "webp") {
        @Override
        boolean matches(byte[] header) {
            return hasBytes(header, 0, 'R', 'I', 'F', 'F')
                    && hasBytes(header, 8, 'W', 'E', 'B', 'P');
        }
    };

    final String contentType;
    final String extension;

    ImageType(String contentType, String extension) {
        this.contentType = contentType;
        this.extension = extension;
    }

    abstract boolean matches(byte[] header);

    static Optional<ImageType> fromContentType(String contentType) {
        return Arrays.stream(values())
                .filter(type -> type.contentType.equals(contentType))
                .findFirst();
    }

    private static boolean hasBytes(byte[] header, int offset, int... expected) {
        if (header.length < offset + expected.length) {
            return false;
        }
        for (int i = 0; i < expected.length; i++) {
            if ((header[offset + i] & 0xFF) != expected[i]) {
                return false;
            }
        }
        return true;
    }
}
