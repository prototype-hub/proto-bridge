package com.gaiys.proto.prototypehub.storage;

import static org.junit.jupiter.api.Assertions.*;

import com.gaiys.proto.prototypehub.exception.PrototypeHubException;
import com.gaiys.proto.prototypehub.storage.paths.SafePaths;
import com.gaiys.proto.prototypehub.storage.video.RevisionVideoFiles;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RevisionVideoFilesTest {
    @TempDir Path directory;

    @Test
    void generatedProgressiveH264AacAndSilentH264RetainOriginalBytes() throws Exception {
        byte[] original = original();
        Path path = file(original);
        assertEquals(4000, RevisionVideoFiles.inspectVideo(path));
        assertArrayEquals(original, Files.readAllBytes(path));
        byte[] silent = original.clone();
        int audio = index(silent, "soun");
        int trak = indexBefore(silent, "trak", audio);
        System.arraycopy("free".getBytes(StandardCharsets.US_ASCII), 0, silent, trak, 4);
        assertEquals(4000, RevisionVideoFiles.inspectVideo(file(silent)));
    }

    @Test
    void containerMetadataRejectsFragmentsExternalReferencesUnsupportedCodecsAndBrokenSampleRanges()
            throws Exception {
        byte[] original = original();
        for (String[] replacement :
                List.of(
                        new String[] {"avc1", "hev1"},
                        new String[] {"mp4a", "ac-3"},
                        new String[] {"udta", "mvex"},
                        new String[] {"ftyp", "free"})) {
            byte[] bytes = original.clone();
            int offset =
                    replacement[0].equals("avc1")
                            ? new String(bytes, StandardCharsets.ISO_8859_1).lastIndexOf("avc1")
                            : index(bytes, replacement[0]);
            System.arraycopy(
                    replacement[1].getBytes(StandardCharsets.US_ASCII), 0, bytes, offset, 4);
            assertThrows(
                    PrototypeHubException.class,
                    () -> RevisionVideoFiles.inspectVideo(file(bytes)));
        }
        byte[] external = original.clone();
        ByteBuffer.wrap(external).putInt(index(external, "url ") + 4, 0);
        assertThrows(
                PrototypeHubException.class, () -> RevisionVideoFiles.inspectVideo(file(external)));
        byte[] offset = original.clone();
        ByteBuffer.wrap(offset).putInt(index(offset, "stco") + 12, Integer.MAX_VALUE);
        assertThrows(
                PrototypeHubException.class, () -> RevisionVideoFiles.inspectVideo(file(offset)));
        byte[] fragmented = Arrays.copyOf(original, original.length + 8);
        ByteBuffer.wrap(fragmented).putInt(original.length, 8);
        System.arraycopy(
                "moof".getBytes(StandardCharsets.US_ASCII), 0, fragmented, original.length + 4, 4);
        assertThrows(
                PrototypeHubException.class,
                () -> RevisionVideoFiles.inspectVideo(file(fragmented)));
        for (int length : List.of(0, 7, 20, original.length - 1))
            assertThrows(
                    Exception.class,
                    () -> RevisionVideoFiles.inspectVideo(file(Arrays.copyOf(original, length))));
    }

    @Test
    void declaredDurationAndVideoSizeHaveStrictBounds() throws Exception {
        byte[] bytes = original();
        int header = index(bytes, "mvhd") + 4;
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        long scale = Integer.toUnsignedLong(buffer.getInt(header + 12));
        for (long ticks : List.of(0L, scale * 86401)) {
            buffer.putInt(header + 16, (int) ticks);
            assertThrows(
                    PrototypeHubException.class,
                    () -> RevisionVideoFiles.inspectVideo(file(bytes)));
        }
        Path oversized = directory.resolve("large.mp4");
        try (var output = new java.io.RandomAccessFile(oversized.toFile(), "rw")) {
            output.setLength(RevisionVideoFiles.MAX_VIDEO_BYTES + 1);
        }
        assertThrows(PrototypeHubException.class, () -> RevisionVideoFiles.inspectVideo(oversized));
    }

    @Test
    void strictUtf8PlainTextVttKeepsOriginalBomCrLfAndOrderedOverlappingCues() throws Exception {
        byte[] original =
                ("\uFEFFWEBVTT\r\n\r\nfirst\r\n00:00.000 --> 00:02.000\r\n原始字幕\r\n"
                                + "\r\n00:01.000 --> 00:03.000\r\nSecond plain cue\r\n")
                        .getBytes(StandardCharsets.UTF_8);
        Path path = file(original);
        RevisionVideoFiles.inspectCaption(path, 4000);
        assertArrayEquals(original, Files.readAllBytes(path));
    }

    @Test
    void captionsRejectMarkupRemoteUrlsStylesInvalidOrderLimitsAndMalformedUtf8() throws Exception {
        for (String cue :
                List.of(
                        "<b>unsafe</b>",
                        "https://private.invalid",
                        "x".repeat(2001),
                        "x\u0000y",
                        "x\u0001y")) {
            String value = "WEBVTT\n\n00:00.000 --> 00:02.000\n" + cue;
            assertThrows(
                    PrototypeHubException.class,
                    () ->
                            RevisionVideoFiles.inspectCaption(
                                    file(value.getBytes(StandardCharsets.UTF_8)), 4000));
        }
        for (String value :
                List.of(
                        "WEBVTT\n\nSTYLE\n::cue {color:red}",
                        "WEBVTT\n\n00:00.000 --> 00:04.001\nToo late",
                        "WEBVTT\n\n00:02.000 --> 00:02.000\nEmpty range",
                        "WEBVTT\n\n00:02.000 --> 00:03.000\nLater\n\n00:01.000 --> 00:02.000\nEarlier",
                        "WEBVTT\n\n00:00.000 --> 00:02.000 align:start\nSettings",
                        "WEBVTT"))
            assertThrows(
                    PrototypeHubException.class,
                    () ->
                            RevisionVideoFiles.inspectCaption(
                                    file(value.getBytes(StandardCharsets.UTF_8)), 4000));
        assertThrows(
                PrototypeHubException.class,
                () -> RevisionVideoFiles.inspectCaption(file(new byte[] {(byte) 0xff}), 4000));
        byte[] tooMany =
                ("WEBVTT\n\n" + "00:00.000 --> 00:01.000\nCue\n\n".repeat(5001))
                        .getBytes(StandardCharsets.UTF_8);
        assertThrows(
                PrototypeHubException.class,
                () -> RevisionVideoFiles.inspectCaption(file(tooMany), 4000));
        assertThrows(
                PrototypeHubException.class,
                () ->
                        RevisionVideoFiles.inspectCaption(
                                file(new byte[RevisionVideoFiles.MAX_CAPTION_BYTES + 1]), 4000));
    }

    @Test
    void reservedBlockPrefixesAreLegalCueIdsButActualReservedBlocksRemainRejected()
            throws Exception {
        for (String id : List.of("NOTE1", "STYLE-scene", "REGION-part")) {
            byte[] caption =
                    ("WEBVTT\n\n" + id + "\n00:00.000 --> 00:02.000\nPlain cue")
                            .getBytes(StandardCharsets.UTF_8);
            RevisionVideoFiles.inspectCaption(file(caption), 4000);
        }
        for (String reserved :
                List.of("STYLE", "REGION", "NOTE", "NOTE comment", "NOTE\tcomment")) {
            byte[] caption =
                    ("WEBVTT\n\n" + reserved + "\n00:00.000 --> 00:02.000\nPlain cue")
                            .getBytes(StandardCharsets.UTF_8);
            assertThrows(
                    PrototypeHubException.class,
                    () -> RevisionVideoFiles.inspectCaption(file(caption), 4000));
        }
    }

    @Test
    void separateImmutableNamespaceRejectsAliasesWrongProjectAndSymlinkParents() throws Exception {
        assertEquals(
                directory.resolve("projects/p/videos/v/content"),
                SafePaths.videoFile(directory, "p", "projects/p/videos/v/content"));
        for (String value :
                List.of(
                        "projects/p/materials/v/content",
                        "projects/q/videos/v/content",
                        "projects/p/videos/v/../v/content",
                        "projects/p/videos/a/b/content",
                        "projects/p/videos/v/content/../content"))
            assertThrows(
                    PrototypeHubException.class, () -> SafePaths.videoFile(directory, "p", value));
        Path parent = directory.resolve("projects/p/videos");
        Files.createDirectories(parent);
        Files.createSymbolicLink(parent.resolve("v"), directory);
        assertThrows(
                PrototypeHubException.class,
                () -> SafePaths.videoFile(directory, "p", "projects/p/videos/v/content"));
        for (String value :
                List.of("../video.mp4", "video.webm", "a\n.mp4", "x".repeat(256) + ".mp4"))
            assertThrows(
                    PrototypeHubException.class, () -> RevisionVideoFiles.filename(value, false));
        assertEquals("Original.MP4", RevisionVideoFiles.filename("Original.MP4", false));
    }

    private byte[] original() throws Exception {
        try (var stream = getClass().getResourceAsStream("/video/original.mp4")) {
            return stream.readAllBytes();
        }
    }

    private Path file(byte[] bytes) throws Exception {
        return Files.write(Files.createTempFile(directory, "video", ".bin"), bytes);
    }

    private int index(byte[] bytes, String text) {
        int offset = new String(bytes, StandardCharsets.ISO_8859_1).indexOf(text);
        assertTrue(offset >= 0, text);
        return offset;
    }

    private int indexBefore(byte[] bytes, String text, int before) {
        int offset = new String(bytes, StandardCharsets.ISO_8859_1).lastIndexOf(text, before);
        assertTrue(offset >= 0, text);
        return offset;
    }
}
