package com.gaiys.proto.prototypehub.storage.video;

import com.gaiys.proto.prototypehub.exception.PrototypeHubException;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** 有界读取原始ISO BMFF元数据；不解码、不转码，也不把视频装入内存。 */
public final class RevisionVideoFiles {
    public static final long MAX_VIDEO_BYTES = 100L * 1024 * 1024;
    public static final int MAX_CAPTION_BYTES = 1024 * 1024;
    public static final long MAX_DURATION_MS = 86_400_000;
    private static final Pattern TIMING =
            Pattern.compile(
                    "((?:[0-9]{2,}:)?[0-5][0-9]:[0-5][0-9]\\.[0-9]{3}) --> ((?:[0-9]{2,}:)?[0-5][0-9]:[0-5][0-9]\\.[0-9]{3})");

    private RevisionVideoFiles() {}

    public static String filename(String name, boolean caption) {
        if (name == null
                || name.isBlank()
                || name.length() > 255
                || name.indexOf('/') >= 0
                || name.indexOf('\\') >= 0
                || name.chars().anyMatch(Character::isISOControl)
                || !name.toLowerCase(Locale.ROOT).endsWith(caption ? ".vtt" : ".mp4"))
            throw caption ? captionInvalid() : invalid();
        return name;
    }

    public static long inspectVideo(Path path) throws IOException {
        long size = Files.size(path);
        if (size > MAX_VIDEO_BYTES) throw tooLarge();
        if (size < 32) throw invalid();
        try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "r")) {
            var parser = new Mp4(file, size);
            return parser.inspect();
        } catch (ArithmeticException | IllegalArgumentException error) {
            throw invalid();
        }
    }

    public static void inspectCaption(Path path, long durationMs) throws IOException {
        if (Files.size(path) > MAX_CAPTION_BYTES) throw tooLarge();
        byte[] bytes;
        try (var input = Files.newInputStream(path)) {
            bytes = input.readNBytes(MAX_CAPTION_BYTES + 1);
        }
        if (bytes.length > MAX_CAPTION_BYTES) throw tooLarge();
        String text;
        try {
            text =
                    StandardCharsets.UTF_8
                            .newDecoder()
                            .onMalformedInput(CodingErrorAction.REPORT)
                            .onUnmappableCharacter(CodingErrorAction.REPORT)
                            .decode(ByteBuffer.wrap(bytes))
                            .toString();
        } catch (java.nio.charset.CharacterCodingException error) {
            throw captionInvalid();
        }
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        if (text.indexOf('\0') >= 0
                || text.indexOf('<') >= 0
                || text.replace(" --> ", "").indexOf('>') >= 0) throw captionInvalid();
        String[] blocks = text.replace("\r\n", "\n").replace('\r', '\n').split("\n[\\t ]*\n", -1);
        if (blocks.length == 0 || !blocks[0].equals("WEBVTT")) throw captionInvalid();
        int count = 0;
        long previousStart = -1;
        for (int i = 1; i < blocks.length; i++) {
            if (blocks[i].isBlank()) continue;
            String[] lines = blocks[i].split("\n", -1);
            int timing = lines[0].contains("-->") ? 0 : 1;
            if (lines.length <= timing + 1
                    || lines[0].equals("STYLE")
                    || lines[0].equals("REGION")
                    || lines[0].equals("NOTE")
                    || lines[0].startsWith("NOTE ")
                    || lines[0].startsWith("NOTE\t")) throw captionInvalid();
            var match = TIMING.matcher(lines[timing]);
            if (!match.matches()) throw captionInvalid();
            long start = timestamp(match.group(1)), end = timestamp(match.group(2));
            if (start < previousStart || start >= end || end > durationMs || ++count > 5000)
                throw captionInvalid();
            previousStart = start;
            String cue =
                    String.join(
                            "\n", java.util.Arrays.copyOfRange(lines, timing + 1, lines.length));
            if (cue.isBlank()
                    || cue.length() > 2000
                    || cue.contains("-->")
                    || cue.matches("(?is).*\\b(?:https?|ftp|file|data):.*")
                    || cue.chars()
                            .anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\t'))
                throw captionInvalid();
        }
        if (count == 0) throw captionInvalid();
    }

    private static long timestamp(String value) {
        String[] parts = value.split(":");
        try {
            long hours = parts.length == 3 ? Long.parseLong(parts[0]) : 0;
            int minute = Integer.parseInt(parts[parts.length - 2]);
            String[] seconds = parts[parts.length - 1].split("\\.");
            return Math.addExact(
                    Math.multiplyExact(hours, 3_600_000),
                    minute * 60_000L
                            + Integer.parseInt(seconds[0]) * 1000L
                            + Integer.parseInt(seconds[1]));
        } catch (RuntimeException error) {
            throw captionInvalid();
        }
    }

    private record Box(String type, long start, long end) {
        long length() {
            return end - start;
        }
    }

    private static final class Mp4 {
        private final RandomAccessFile file;
        private final long size;
        private final List<Box> media = new ArrayList<>();

        Mp4(RandomAccessFile file, long size) {
            this.file = file;
            this.size = size;
        }

        long inspect() throws IOException {
            List<Box> root = boxes(0, size);
            Box ftyp = one(root, "ftyp"), moov = one(root, "moov");
            if (ftyp.length() < 8
                    || ftyp.length() % 4 != 0
                    || root.stream().anyMatch(b -> b.type.equals("moof"))) throw invalid();
            boolean brand = false;
            for (long p = ftyp.start; p < ftyp.end; p += 4) {
                if (p == ftyp.start + 4) continue;
                if (Set.of("isom", "iso2", "iso3", "iso4", "iso5", "iso6", "mp41", "mp42", "avc1")
                        .contains(type(p))) brand = true;
            }
            if (!brand) throw invalid();
            root.stream().filter(b -> b.type.equals("mdat") && b.length() > 0).forEach(media::add);
            if (media.isEmpty()) throw invalid();
            var movie = boxes(moov.start, moov.end);
            if (movie.stream().anyMatch(b -> b.type.equals("mvex"))) throw invalid();
            long duration = duration(one(movie, "mvhd"));
            boolean video = false;
            for (Box track : movie)
                if (track.type.equals("trak")) {
                    var trak = boxes(track.start, track.end);
                    Box tkhd = one(trak, "tkhd");
                    require(tkhd, 84);
                    var mdiaBox = one(trak, "mdia");
                    var mdia = boxes(mdiaBox.start, mdiaBox.end);
                    long trackDuration = duration(one(mdia, "mdhd"));
                    if (trackDuration > MAX_DURATION_MS) throw invalid();
                    Box handler = one(mdia, "hdlr");
                    require(handler, 24);
                    String kind = type(handler.start + 8);
                    if (!kind.equals("vide") && !kind.equals("soun")) throw invalid();
                    video |= kind.equals("vide");
                    Box minfBox = one(mdia, "minf");
                    var minf = boxes(minfBox.start, minfBox.end);
                    Box dinf = one(minf, "dinf");
                    Box dref = one(boxes(dinf.start, dinf.end), "dref");
                    require(dref, 8);
                    var refs = boxes(dref.start + 8, dref.end);
                    if (u32(dref.start + 4) != 1
                            || refs.size() != 1
                            || !refs.get(0).type.equals("url ")
                            || refs.get(0).length() != 4
                            || u32(refs.get(0).start) != 1) throw invalid();
                    Box stbl = one(minf, "stbl");
                    samples(boxes(stbl.start, stbl.end), kind);
                }
            if (!video) throw invalid();
            return duration;
        }

        private long duration(Box box) throws IOException {
            require(box, box.type.equals("mvhd") ? 100 : 24);
            long version = u32(box.start) >>> 24;
            long scale, ticks;
            if (version == 0) {
                scale = u32(box.start + 12);
                ticks = u32(box.start + 16);
            } else if (version == 1) {
                require(box, box.type.equals("mvhd") ? 112 : 36);
                scale = u32(box.start + 20);
                ticks = u64(box.start + 24);
            } else throw invalid();
            if (scale == 0 || ticks == 0) throw invalid();
            long millis = Math.multiplyExact(ticks, 1000) / scale;
            if (millis < 1 || millis > MAX_DURATION_MS) throw invalid();
            return millis;
        }

        private void samples(List<Box> table, String kind) throws IOException {
            Box stsd = one(table, "stsd");
            require(stsd, 8);
            var formats = boxes(stsd.start + 8, stsd.end);
            if (u32(stsd.start + 4) != 1 || formats.size() != 1) throw invalid();
            Box codec = formats.get(0);
            require(codec, kind.equals("vide") ? 78 : 28);
            if (u16(codec.start + 6) != 1) throw invalid();
            if (kind.equals("vide")) {
                if (!Set.of("avc1", "avc3").contains(codec.type)
                        || u16(codec.start + 24) == 0
                        || u16(codec.start + 26) == 0) throw invalid();
                Box avcc = one(boxes(codec.start + 78, codec.end), "avcC");
                require(avcc, 7);
                if (u8(avcc.start) != 1 || (u8(avcc.start + 4) & 3) == 2) throw invalid();
                long p = avcc.start + 6;
                int sps = u8(avcc.start + 5) & 31;
                if (sps == 0) throw invalid();
                for (int i = 0; i < sps; i++) {
                    if (p + 2 > avcc.end) throw invalid();
                    int n = u16(p);
                    p += 2;
                    if (n < 1 || p + n > avcc.end || (u8(p) & 31) != 7) throw invalid();
                    p += n;
                }
                if (p >= avcc.end) throw invalid();
                int pps = u8(p++);
                if (pps == 0) throw invalid();
                for (int i = 0; i < pps; i++) {
                    if (p + 2 > avcc.end) throw invalid();
                    int n = u16(p);
                    p += 2;
                    if (n < 1 || p + n > avcc.end || (u8(p) & 31) != 8) throw invalid();
                    p += n;
                }
            } else {
                if (!codec.type.equals("mp4a")
                        || u16(codec.start + 8) != 0
                        || u16(codec.start + 16) == 0
                        || u32(codec.start + 24) == 0) throw invalid();
                Box esds = one(boxes(codec.start + 28, codec.end), "esds");
                require(esds, 8);
                aac(esds);
            }
            Box stsz = one(table, "stsz"), stsc = one(table, "stsc"), stts = one(table, "stts");
            require(stsz, 12);
            require(stsc, 8);
            require(stts, 8);
            long fixed = u32(stsz.start + 4),
                    count = u32(stsz.start + 8),
                    runs = u32(stsc.start + 4);
            if (count == 0
                    || count > size
                    || runs == 0
                    || stsc.length() != 8 + runs * 12
                    || stsz.length() != 12 + (fixed == 0 ? count * 4 : 0)) throw invalid();
            long timeRuns = u32(stts.start + 4), timed = 0;
            if (stts.length() != 8 + timeRuns * 8 || timeRuns == 0) throw invalid();
            for (long i = 0; i < timeRuns; i++) {
                long n = u32(stts.start + 8 + i * 8);
                if (n == 0 || u32(stts.start + 12 + i * 8) == 0) throw invalid();
                timed = Math.addExact(timed, n);
            }
            if (timed != count) throw invalid();
            Box offsets = optional(table, "stco");
            boolean wide = false;
            if (offsets == null) {
                offsets = one(table, "co64");
                wide = true;
            } else if (optional(table, "co64") != null) throw invalid();
            require(offsets, 8);
            long chunks = u32(offsets.start + 4);
            if (chunks == 0 || offsets.length() != 8 + chunks * (wide ? 8 : 4)) throw invalid();
            long sample = 0, run = 0, next = 1, perChunk = 0;
            for (long chunk = 1; chunk <= chunks; chunk++) {
                if (chunk == next) {
                    long p = stsc.start + 8 + run * 12;
                    if (u32(p) != chunk || u32(p + 8) != 1) throw invalid();
                    perChunk = u32(p + 4);
                    if (perChunk == 0) throw invalid();
                    run++;
                    next = run < runs ? u32(p + 12) : Long.MAX_VALUE;
                    if (next <= chunk || next != Long.MAX_VALUE && next > chunks) throw invalid();
                }
                long
                        offset =
                                wide
                                        ? u64(offsets.start + 8 + (chunk - 1) * 8)
                                        : u32(offsets.start + 8 + (chunk - 1) * 4),
                        bytes = 0;
                if (perChunk > count - sample) throw invalid();
                if (fixed != 0) {
                    bytes = Math.multiplyExact(fixed, perChunk);
                    sample += perChunk;
                } else
                    for (long n = 0; n < perChunk; n++, sample++) {
                        long length = fixed != 0 ? fixed : u32(stsz.start + 12 + sample * 4);
                        if (length == 0) throw invalid();
                        bytes = Math.addExact(bytes, length);
                    }
                long end = Math.addExact(offset, bytes);
                if (media.stream().noneMatch(b -> offset >= b.start && end <= b.end))
                    throw invalid();
            }
            if (sample != count || run != runs) throw invalid();
        }

        private void aac(Box esds) throws IOException {
            long[] outer = descriptor(esds.start + 4, esds.end, 3);
            long p = outer[0];
            if (p + 3 > outer[1]) throw invalid();
            int flags = u8(p + 2);
            p += 3;
            if ((flags & 128) != 0) p += 2;
            if ((flags & 64) != 0) {
                if (p >= outer[1]) throw invalid();
                p += 1 + u8(p);
            }
            if ((flags & 32) != 0) p += 2;
            long[] decoder = descriptor(p, outer[1], 4);
            if (decoder[1] - decoder[0] < 13 || u8(decoder[0]) != 0x40) throw invalid();
            long[] specific = descriptor(decoder[0] + 13, decoder[1], 5);
            if (specific[1] - specific[0] < 2 || !Set.of(2, 5, 29).contains(u8(specific[0]) >>> 3))
                throw invalid();
        }

        private long[] descriptor(long p, long end, int tag) throws IOException {
            if (p >= end || u8(p++) != tag) throw invalid();
            long length = 0;
            for (int i = 0; i < 4; i++) {
                if (p >= end) throw invalid();
                int part = u8(p++);
                length = length * 128 + (part & 127);
                if ((part & 128) == 0) {
                    if (length > end - p) throw invalid();
                    return new long[] {p, p + length};
                }
            }
            throw invalid();
        }

        private List<Box> boxes(long start, long end) throws IOException {
            var result = new ArrayList<Box>();
            for (long p = start; p < end; ) {
                if (end - p < 8) throw invalid();
                long length = u32(p), header = 8;
                String type = type(p + 4);
                if (length == 1) {
                    if (end - p < 16) throw invalid();
                    length = u64(p + 8);
                    header = 16;
                } else if (length == 0) length = end - p;
                if (length < header || length > end - p || result.size() >= 100_000)
                    throw invalid();
                result.add(new Box(type, p + header, p + length));
                p += length;
            }
            return result;
        }

        private Box one(List<Box> boxes, String type) {
            Box box = optional(boxes, type);
            if (box == null) throw invalid();
            return box;
        }

        private Box optional(List<Box> boxes, String type) {
            Box found = null;
            for (Box b : boxes)
                if (b.type.equals(type)) {
                    if (found != null) throw invalid();
                    found = b;
                }
            return found;
        }

        private void require(Box box, long minimum) {
            if (box.length() < minimum) throw invalid();
        }

        private int u8(long offset) throws IOException {
            file.seek(offset);
            return file.readUnsignedByte();
        }

        private int u16(long offset) throws IOException {
            file.seek(offset);
            return file.readUnsignedShort();
        }

        private long u32(long offset) throws IOException {
            file.seek(offset);
            return Integer.toUnsignedLong(file.readInt());
        }

        private long u64(long offset) throws IOException {
            file.seek(offset);
            long value = file.readLong();
            if (value < 0) throw invalid();
            return value;
        }

        private String type(long offset) throws IOException {
            file.seek(offset);
            byte[] bytes = new byte[4];
            file.readFully(bytes);
            return new String(bytes, StandardCharsets.ISO_8859_1);
        }
    }

    public static PrototypeHubException invalid() {
        return error("video_file_invalid", 400);
    }

    public static PrototypeHubException tooLarge() {
        return error("video_file_too_large", 400);
    }

    public static PrototypeHubException missing() {
        return error("video_file_missing", 404);
    }

    public static PrototypeHubException captionInvalid() {
        return error("video_caption_invalid", 400);
    }

    private static PrototypeHubException error(String key, int status) {
        return new PrototypeHubException(
                "error.prototype-hub." + key,
                "PROTOTYPE_HUB_" + key.toUpperCase(Locale.ROOT),
                status);
    }
}
