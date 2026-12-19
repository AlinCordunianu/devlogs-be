package devlogs_api.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** The tests that run ffprobe are skipped where FFmpeg is not installed. */
class VideoInspectorTest {

    private final String ffmpeg = System.getenv().getOrDefault("FFMPEG_PATH", "ffmpeg");
    private final VideoInspector inspector =
            new VideoInspector(System.getenv().getOrDefault("FFPROBE_PATH", "ffprobe"));

    @TempDir
    Path folder;

    @Test
    void judgesTheReportedStreams() throws Exception {
        var portrait = VideoInspector.evaluate(VideoType.MP4, """
                {"streams":[{"codec_type":"video","codec_name":"h264","width":1920,"height":1080,
                  "side_data_list":[{"rotation":-90}]}],"format":{"duration":"2.0"}}""");
        assertEquals(new VideoInspector.Dimensions(1080, 1920), portrait);

        rejected("""
                {"streams":[{"codec_type":"video","codec_name":"hevc","width":9,"height":9}],
                 "format":{"duration":"1"}}""");
        rejected("""
                {"streams":[{"codec_type":"audio","codec_name":"aac"}],"format":{"duration":"1"}}""");
        rejected("""
                {"streams":[{"codec_type":"video","codec_name":"h264","width":9,"height":9}],
                 "format":{}}""");
    }

    @Test
    void acceptsRealVideos() throws Exception {
        assertEquals(new VideoInspector.Dimensions(320, 180),
                inspector.inspect(VideoType.MP4, encode("a.mp4", "libx264", "-movflags", "+faststart")));
        assertEquals(new VideoInspector.Dimensions(320, 180),
                inspector.inspect(VideoType.WEBM, encode("a.webm", "libvpx-vp9")));
    }

    @Test
    void rejectsCutOffWrongAndForeignFiles() throws Exception {
        Path mp4 = encode("b.mp4", "libx264", "-movflags", "+faststart");
        Path webm = encode("b.webm", "libvpx-vp9");

        assertInvalid(VideoType.MP4, half(mp4));
        assertInvalid(VideoType.WEBM, half(webm));
        assertInvalid(VideoType.MP4, webm);
        assertInvalid(VideoType.MP4,
                Files.writeString(folder.resolve("c.mp4"), "\0\0\0\30ftypisom<html></html>"));
    }

    @Test
    void reportsAMissingFfprobeWithoutBlamingTheFile() {
        var missing = new VideoInspector("no-such-ffprobe");

        assertThrows(ResponseStatusException.class,
                () -> missing.inspect(VideoType.MP4, folder.resolve("a.mp4")));
    }

    private static void rejected(String report) {
        assertThrows(VideoInspector.InvalidVideoException.class,
                () -> VideoInspector.evaluate(VideoType.MP4, report));
    }

    private void assertInvalid(VideoType type, Path file) {
        assertThrows(VideoInspector.InvalidVideoException.class,
                () -> inspector.inspect(type, file), file.getFileName().toString());
    }

    private Path half(Path file) throws IOException {
        byte[] data = Files.readAllBytes(file);
        return Files.write(folder.resolve("half-" + file.getFileName()),
                Arrays.copyOf(data, data.length / 2));
    }

    private Path encode(String name, String codec, String... options) throws Exception {
        Path file = folder.resolve(name);
        List<String> command = new ArrayList<>(List.of(ffmpeg, "-v", "error", "-f", "lavfi",
                "-i", "testsrc2=size=320x180:rate=25:duration=2", "-pix_fmt", "yuv420p",
                "-c:v", codec));
        command.addAll(List.of(options));
        command.add(file.toString());
        try {
            assertEquals(0, new ProcessBuilder(command).inheritIO().start().waitFor());
        } catch (IOException e) {
            assumeTrue(false, "FFmpeg is not installed");
        }
        return file;
    }
}
