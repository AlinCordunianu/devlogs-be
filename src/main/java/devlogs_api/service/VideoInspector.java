package devlogs_api.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/**
 * Checks a video with ffprobe. Every packet is read, which finds wrong formats
 * and cut-off files, but frames are not decoded.
 */
@Component
public class VideoInspector {

    static final int MAX_DIMENSION = 4096;
    private static final long TIMEOUT_SECONDS = 60;

    private static final Logger log = LoggerFactory.getLogger(VideoInspector.class);
    private static final JsonMapper json = JsonMapper.builder().build();

    private final String ffprobe;

    public VideoInspector(@Value("${media.ffprobe-path:ffprobe}") String ffprobe) {
        this.ffprobe = ffprobe;
    }

    record Dimensions(int width, int height) {}

    static class InvalidVideoException extends Exception {
        InvalidVideoException(String message) {
            super(message);
        }
    }

    Dimensions inspect(VideoType type, Path file) throws InvalidVideoException {
        Path output = null;
        Path errors = null;
        try {
            output = Files.createTempFile("ffprobe", ".json");
            errors = Files.createTempFile("ffprobe", ".log");
            Process process = new ProcessBuilder(
                    ffprobe,
                    "-v", "error",
                    // Nothing inside the file may make ffprobe open anything else.
                    "-protocol_whitelist", "file",
                    "-f", type.demuxer,
                    "-count_packets",
                    "-show_entries",
                    "format=duration:stream=codec_type,codec_name,width,height"
                            + ":stream_disposition=attached_pic:stream_side_data=rotation",
                    "-of", "json",
                    file.toAbsolutePath().toString())
                    .redirectOutput(output.toFile())
                    .redirectError(errors.toFile())
                    .start();

            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new InvalidVideoException("The video took too long to check");
            }

            String problems = Files.readString(errors);
            if (process.exitValue() != 0
                    || problems.contains("partial file")
                    || problems.contains("ended prematurely")) {
                throw new InvalidVideoException("The video is damaged or incomplete");
            }

            return evaluate(type, Files.readString(output));
        } catch (IOException e) {
            log.error("Could not run ffprobe at '{}'. Is FFmpeg installed?", ffprobe, e);
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Video checking is not available on the server",
                    e
            );
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Video checking was interrupted"
            );
        } finally {
            delete(output);
            delete(errors);
        }
    }

    static Dimensions evaluate(VideoType type, String report) throws InvalidVideoException {
        JsonNode root = json.readTree(report);
        Dimensions dimensions = null;

        for (JsonNode stream : root.path("streams")) {
            String kind = stream.path("codec_type").asString("");
            String codec = stream.path("codec_name").asString("");

            if (kind.equals("audio") && !type.audioCodecs.contains(codec)) {
                throw new InvalidVideoException("Unsupported audio codec: " + codec);
            }
            // Cover art is stored as a video stream.
            if (!kind.equals("video")
                    || stream.path("disposition").path("attached_pic").asInt(0) == 1) {
                continue;
            }
            if (!type.videoCodecs.contains(codec)) {
                throw new InvalidVideoException("Unsupported video codec: " + codec
                        + ". Use H.264 for MP4, or VP9 for WebM");
            }

            int width = stream.path("width").asInt(0);
            int height = stream.path("height").asInt(0);
            if (width <= 0 || height <= 0) {
                throw new InvalidVideoException("The video has no picture size");
            }
            if (width > MAX_DIMENSION || height > MAX_DIMENSION) {
                throw new InvalidVideoException("Videos can be at most 4096 pixels wide or high");
            }

            // Phones often store portrait video sideways with a rotation flag.
            boolean sideways = false;
            for (JsonNode data : stream.path("side_data_list")) {
                sideways |= Math.abs(data.path("rotation").asInt(0)) % 180 == 90;
            }
            dimensions = sideways ? new Dimensions(height, width) : new Dimensions(width, height);
        }

        if (dimensions == null) {
            throw new InvalidVideoException("The file has no video track");
        }

        double duration;
        try {
            duration = Double.parseDouble(root.path("format").path("duration").asString("0"));
        } catch (NumberFormatException e) {
            duration = 0;
        }
        if (!(duration > 0)) {
            throw new InvalidVideoException("The video has no duration");
        }

        return dimensions;
    }

    private static void delete(Path file) {
        if (file == null) {
            return;
        }
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            log.warn("Could not delete temporary file {}", file, e);
        }
    }
}
