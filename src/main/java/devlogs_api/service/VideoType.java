package devlogs_api.service;

import java.util.Arrays;
import java.util.Optional;
import java.util.Set;

/** Accepted video containers, with the codecs that browsers can play in them. */
enum VideoType {

    MP4("video/mp4", "mp4", "mov",
            Set.of("h264", "vp9", "av1"), Set.of("aac", "mp3", "opus")) {
        @Override
        boolean matches(byte[] header) {
            return header.length >= 8 && header[4] == 'f' && header[5] == 't'
                    && header[6] == 'y' && header[7] == 'p';
        }
    },
    WEBM("video/webm", "webm", "matroska",
            Set.of("vp8", "vp9", "av1"), Set.of("opus", "vorbis")) {
        @Override
        boolean matches(byte[] header) {
            return header.length >= 4 && (header[0] & 0xFF) == 0x1A && header[1] == 0x45
                    && (header[2] & 0xFF) == 0xDF && (header[3] & 0xFF) == 0xA3;
        }
    };

    final String contentType;
    final String extension;
    /** The only ffprobe reader allowed to open the file. */
    final String demuxer;
    final Set<String> videoCodecs;
    final Set<String> audioCodecs;

    VideoType(String contentType, String extension, String demuxer,
              Set<String> videoCodecs, Set<String> audioCodecs) {
        this.contentType = contentType;
        this.extension = extension;
        this.demuxer = demuxer;
        this.videoCodecs = videoCodecs;
        this.audioCodecs = audioCodecs;
    }

    abstract boolean matches(byte[] header);

    static Optional<VideoType> fromContentType(String contentType) {
        return Arrays.stream(values())
                .filter(type -> type.contentType.equals(contentType))
                .findFirst();
    }
}
