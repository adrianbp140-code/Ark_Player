package com.arkplayer.extractor;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;







public final class AiffMetadataExtractor {

    private static final int FOURCC_FORM = fourCc("FORM");
    private static final int FOURCC_AIFF = fourCc("AIFF");
    private static final int FOURCC_AIFC = fourCc("AIFC");
    private static final int FOURCC_COMM = fourCc("COMM");
    private static final int FOURCC_ID3 = fourCc("ID3 ");
    private static final int FOURCC_NAME = fourCc("NAME");
    private static final int FOURCC_AUTH = fourCc("AUTH");
    private static final int FOURCC_COPYRIGHT = fourCc("(c) ");
    private static final int FOURCC_ANNO = fourCc("ANNO");

    private static final int MAX_ID3_BYTES = 8 * 1024 * 1024;

    private AiffMetadataExtractor() {
    }

    public static final class Metadata {
        @Nullable
        public final String title;
        @Nullable
        public final String artist;
        @Nullable
        public final String albumArtist;
        @Nullable
        public final String album;
        @Nullable
        public final String genre;
        @Nullable
        public final String releaseDate;
        @Nullable
        public final byte[] artwork;
        public final int sampleRate;
        public final int bitDepth;
        public final int channels;
        public final long durationMs;

        private Metadata(
                @Nullable String title,
                @Nullable String artist,
                @Nullable String albumArtist,
                @Nullable String album,
                @Nullable String genre,
                @Nullable String releaseDate,
                @Nullable byte[] artwork,
                int sampleRate,
                int bitDepth,
                int channels,
                long durationMs) {
            this.title = title;
            this.artist = artist;
            this.albumArtist = albumArtist;
            this.album = album;
            this.genre = genre;
            this.releaseDate = releaseDate;
            this.artwork = artwork;
            this.sampleRate = sampleRate;
            this.bitDepth = bitDepth;
            this.channels = channels;
            this.durationMs = durationMs;
        }
    }

    @Nullable
    public static Metadata parse(
            @Nullable byte[] headBytes,
            @Nullable byte[] tailBytes,
            @Nullable String fileName) {
        Builder builder = new Builder();

        parseAiffChunks(headBytes, builder);
        parseId3InBytes(headBytes, builder);

        if (tailBytes != null && tailBytes.length > 0 && tailBytes != headBytes) {
            parseId3InBytes(tailBytes, builder);
        }

        if (builder.title == null) {
            builder.title = stripExtension(fileName);
        }

        return builder.hasData() ? builder.build() : null;
    }

    private static void parseAiffChunks(@Nullable byte[] bytes, @NonNull Builder builder) {
        if (bytes == null || bytes.length < 12) {
            return;
        }

        int form = readInt(bytes, 0);
        int type = readInt(bytes, 8);

        if (form != FOURCC_FORM || (type != FOURCC_AIFF && type != FOURCC_AIFC)) {
            return;
        }

        long formSize = readUnsignedInt(bytes, 4);
        long formEnd = formSize > 0 ? Math.min(bytes.length, 8L + formSize) : bytes.length;
        long pos = 12L;

        while (pos + 8 <= formEnd && pos + 8 <= bytes.length) {
            int chunkStart = (int) pos;
            int chunkId = readInt(bytes, chunkStart);
            long chunkSize = readUnsignedInt(bytes, chunkStart + 4);
            long dataStart = pos + 8L;
            long dataEnd = dataStart + chunkSize;

            if (chunkSize < 0 || dataStart > bytes.length) {
                break;
            }

            int availableStart = (int) dataStart;
            int availableEnd = (int) Math.min(Math.min(dataEnd, formEnd), bytes.length);
            int availableLength = Math.max(0, availableEnd - availableStart);

            if (chunkId == FOURCC_COMM && availableLength >= 18) {
                parseComm(bytes, availableStart, availableLength, builder);
            } else if (chunkId == FOURCC_ID3 && availableLength >= 10) {
                parseId3Tag(bytes, availableStart, availableEnd, builder);
            } else if (chunkId == FOURCC_NAME) {
                builder.title = prefer(builder.title, decodeAiffText(bytes, availableStart, availableLength));
            } else if (chunkId == FOURCC_AUTH) {
                builder.artist = prefer(builder.artist, decodeAiffText(bytes, availableStart, availableLength));
            } else if (chunkId == FOURCC_COPYRIGHT) {
                builder.releaseDate = prefer(builder.releaseDate, decodeAiffText(bytes, availableStart, availableLength));
            } else if (chunkId == FOURCC_ANNO) {
                builder.comment = prefer(builder.comment, decodeAiffText(bytes, availableStart, availableLength));
            }

            long next = dataEnd + (chunkSize & 1L);

            if (next <= pos) {
                break;
            }

            if (next > bytes.length) {
                break;
            }

            pos = next;
        }
    }

    private static void parseComm(
            @NonNull byte[] bytes,
            int offset,
            int length,
            @NonNull Builder builder) {
        if (length < 18) {
            return;
        }

        int channels = readUnsignedShort(bytes, offset);
        long sampleFrames = readUnsignedInt(bytes, offset + 2);
        int bitDepth = readUnsignedShort(bytes, offset + 6);
        int sampleRate = (int) Math.round(readIeeeExtended80(bytes, offset + 8));

        if (channels > 0) {
            builder.channels = channels;
        }

        if (bitDepth > 0) {
            builder.bitDepth = bitDepth;
        }

        if (sampleRate > 0) {
            builder.sampleRate = sampleRate;

            if (sampleFrames > 0) {
                builder.durationMs = (sampleFrames * 1000L) / sampleRate;
            }
        }
    }

    private static void parseId3InBytes(@Nullable byte[] bytes, @NonNull Builder builder) {
        if (bytes == null || bytes.length < 10) {
            return;
        }

        for (int pos = 0; pos + 10 <= bytes.length; pos++) {
            if (!isId3Header(bytes, pos)) {
                continue;
            }

            int tagSize = id3TotalSize(bytes, pos);

            if (tagSize <= 10 || tagSize > MAX_ID3_BYTES) {
                continue;
            }

            int tagEnd = Math.min(bytes.length, pos + tagSize);
            parseId3Tag(bytes, pos, tagEnd, builder);
            pos = tagEnd - 1;
        }
    }

    private static void parseId3Tag(
            @NonNull byte[] bytes,
            int offset,
            int end,
            @NonNull Builder builder) {
        if (!isId3Header(bytes, offset) || end - offset < 10) {
            return;
        }

        int majorVersion = bytes[offset + 3] & 0xFF;

        if (majorVersion < 2 || majorVersion > 4) {
            return;
        }

        int tagSize = id3TotalSize(bytes, offset);
        int tagEnd = Math.min(end, offset + tagSize);

        if (tagEnd <= offset + 10) {
            return;
        }

        int flags = bytes[offset + 5] & 0xFF;
        boolean globalUnsync = (flags & 0x80) != 0;
        int pos = offset + 10;

        if ((flags & 0x40) != 0 && pos + 4 <= tagEnd) {
            int extSize = majorVersion == 4 ? syncSafeToInt(bytes, pos) : readInt(bytes, pos);
            int advance = majorVersion == 3 ? extSize + 4 : extSize;

            if (advance > 0 && pos + advance <= tagEnd) {
                pos += advance;
            }
        }

        if (majorVersion == 2) {
            parseId3v22Frames(bytes, pos, tagEnd, globalUnsync, builder);
        } else {
            parseId3v23Or24Frames(bytes, pos, tagEnd, majorVersion, globalUnsync, builder);
        }
    }

    private static void parseId3v23Or24Frames(
            @NonNull byte[] bytes,
            int pos,
            int tagEnd,
            int majorVersion,
            boolean globalUnsync,
            @NonNull Builder builder) {
        while (pos + 10 <= tagEnd) {
            String frameId = ascii(bytes, pos, 4);

            if (frameId.trim().isEmpty()) {
                break;
            }

            int frameSize = majorVersion == 4 ? syncSafeToInt(bytes, pos + 4) : readInt(bytes, pos + 4);

            if (frameSize <= 0 || frameSize > tagEnd - (pos + 10)) {
                break;
            }

            int dataStart = pos + 10;
            int dataEnd = dataStart + frameSize;
            byte[] frameData = Arrays.copyOfRange(bytes, dataStart, dataEnd);

            if (globalUnsync) {
                frameData = removeUnsynchronization(frameData);
            }

            applyId3Frame(frameId, frameData, builder);
            pos = dataEnd;
        }
    }

    private static void parseId3v22Frames(
            @NonNull byte[] bytes,
            int pos,
            int tagEnd,
            boolean globalUnsync,
            @NonNull Builder builder) {
        while (pos + 6 <= tagEnd) {
            String frameId = ascii(bytes, pos, 3);

            if (frameId.trim().isEmpty()) {
                break;
            }

            int frameSize = ((bytes[pos + 3] & 0xFF) << 16)
                    | ((bytes[pos + 4] & 0xFF) << 8)
                    | (bytes[pos + 5] & 0xFF);

            if (frameSize <= 0 || frameSize > tagEnd - (pos + 6)) {
                break;
            }

            int dataStart = pos + 6;
            int dataEnd = dataStart + frameSize;
            byte[] frameData = Arrays.copyOfRange(bytes, dataStart, dataEnd);

            if (globalUnsync) {
                frameData = removeUnsynchronization(frameData);
            }

            applyId3Frame(frameId, frameData, builder);
            pos = dataEnd;
        }
    }

    private static void applyId3Frame(
            @NonNull String frameId,
            @NonNull byte[] data,
            @NonNull Builder builder) {
        switch (frameId) {
            case "TIT2":
            case "TT2":
                builder.title = prefer(builder.title, decodeTextFrame(data));
                break;

            case "TPE1":
            case "TP1":
                builder.artist = prefer(builder.artist, decodeTextFrame(data));
                break;

            case "TPE2":
            case "TP2":
                builder.albumArtist = prefer(builder.albumArtist, decodeTextFrame(data));
                break;

            case "TALB":
            case "TAL":
                builder.album = prefer(builder.album, decodeTextFrame(data));
                break;

            case "TCON":
            case "TCO":
                builder.genre = prefer(builder.genre, decodeTextFrame(data));
                break;

            case "TDRC":
            case "TYER":
            case "TDR":
            case "TYE":
                builder.releaseDate = prefer(builder.releaseDate, decodeTextFrame(data));
                break;

            case "APIC":
                builder.artwork = preferBytes(builder.artwork, decodeApicFrame(data));
                break;

            case "PIC":
                builder.artwork = preferBytes(builder.artwork, decodePicFrame(data));
                break;

            default:
                break;
        }
    }

    @Nullable
    private static String decodeAiffText(@NonNull byte[] bytes, int offset, int length) {
        if (length <= 0 || offset < 0 || offset + length > bytes.length) {
            return null;
        }

        int end = offset + length;

        while (end > offset && (bytes[end - 1] == 0 || bytes[end - 1] == ' ')) {
            end--;
        }

        if (end <= offset) {
            return null;
        }

        String utf8 = cleanText(new String(bytes, offset, end - offset, StandardCharsets.UTF_8));

        if (utf8 != null && !utf8.contains("\uFFFD")) {
            return utf8;
        }

        try {
            return cleanText(new String(bytes, offset, end - offset, Charset.forName("x-MacRoman")));
        } catch (Exception ignored) {
            return cleanText(new String(bytes, offset, end - offset, StandardCharsets.ISO_8859_1));
        }
    }

    @Nullable
    private static String decodeTextFrame(@NonNull byte[] data) {
        if (data.length < 2) {
            return null;
        }

        Charset charset = charsetForEncoding(data[0] & 0xFF);
        String value = new String(data, 1, data.length - 1, charset);
        return cleanText(value);
    }

    @Nullable
    private static byte[] decodeApicFrame(@NonNull byte[] data) {
        if (data.length < 5) {
            return null;
        }

        int encoding = data[0] & 0xFF;
        int pos = 1;

        while (pos < data.length && data[pos] != 0) {
            pos++;
        }

        if (pos >= data.length) {
            return findImagePayload(data, 1);
        }

        pos++;

        if (pos >= data.length) {
            return null;
        }

        pos++;

        pos = skipEncodedTerminatedText(data, pos, encoding);

        if (pos >= data.length) {
            return findImagePayload(data, 1);
        }

        byte[] artwork = Arrays.copyOfRange(data, pos, data.length);
        return looksLikeImage(artwork) ? artwork : findImagePayload(data, pos);
    }

    @Nullable
    private static byte[] decodePicFrame(@NonNull byte[] data) {
        if (data.length < 6) {
            return null;
        }

        int encoding = data[0] & 0xFF;
        int pos = 1 + 3;

        if (pos >= data.length) {
            return null;
        }

        pos++;
        pos = skipEncodedTerminatedText(data, pos, encoding);

        if (pos >= data.length) {
            return findImagePayload(data, 1);
        }

        byte[] artwork = Arrays.copyOfRange(data, pos, data.length);
        return looksLikeImage(artwork) ? artwork : findImagePayload(data, pos);
    }

    private static int skipEncodedTerminatedText(@NonNull byte[] data, int pos, int encoding) {
        if (encoding == 0 || encoding == 3) {
            while (pos < data.length && data[pos] != 0) {
                pos++;
            }

            return Math.min(data.length, pos + 1);
        }

        while (pos + 1 < data.length) {
            if (data[pos] == 0 && data[pos + 1] == 0) {
                return Math.min(data.length, pos + 2);
            }

            pos += 2;
        }

        return data.length;
    }

    @Nullable
    private static byte[] findImagePayload(@NonNull byte[] data, int start) {
        int pos = Math.max(0, start);

        while (pos + 8 < data.length) {
            if (isImageStart(data, pos)) {
                return Arrays.copyOfRange(data, pos, data.length);
            }

            pos++;
        }

        return null;
    }

    private static boolean looksLikeImage(@Nullable byte[] bytes) {
        return bytes != null && bytes.length > 8 && isImageStart(bytes, 0);
    }

    private static boolean isImageStart(@NonNull byte[] data, int pos) {
        if (pos + 8 > data.length) {
            return false;
        }

        return ((data[pos] & 0xFF) == 0xFF && (data[pos + 1] & 0xFF) == 0xD8)
                || (data[pos] == (byte) 0x89
                && data[pos + 1] == 0x50
                && data[pos + 2] == 0x4E
                && data[pos + 3] == 0x47)
                || (data[pos] == 'G' && data[pos + 1] == 'I' && data[pos + 2] == 'F')
                || (data[pos] == 'R'
                && data[pos + 1] == 'I'
                && data[pos + 2] == 'F'
                && data[pos + 3] == 'F'
                && pos + 12 <= data.length
                && data[pos + 8] == 'W'
                && data[pos + 9] == 'E'
                && data[pos + 10] == 'B'
                && data[pos + 11] == 'P');
    }

    @NonNull
    private static byte[] removeUnsynchronization(@NonNull byte[] data) {
        byte[] out = new byte[data.length];
        int write = 0;

        for (int read = 0; read < data.length; read++) {
            if (read + 1 < data.length
                    && (data[read] & 0xFF) == 0xFF
                    && data[read + 1] == 0) {
                out[write++] = data[read];
                read++;
            } else {
                out[write++] = data[read];
            }
        }

        return Arrays.copyOf(out, write);
    }

    @Nullable
    private static String cleanText(@Nullable String value) {
        if (value == null) {
            return null;
        }

        String cleaned = value
                .replace('\u0000', ' ')
                .replaceAll("\\s+", " ")
                .trim();

        return cleaned.isEmpty() ? null : cleaned;
    }

    @Nullable
    private static String prefer(@Nullable String current, @Nullable String candidate) {
        return current == null && candidate != null ? candidate : current;
    }

    @Nullable
    private static byte[] preferBytes(@Nullable byte[] current, @Nullable byte[] candidate) {
        return current == null && candidate != null && candidate.length > 0 ? candidate : current;
    }

    @Nullable
    private static String stripExtension(@Nullable String fileName) {
        String value = cleanText(fileName);

        if (value == null) {
            return null;
        }

        int slash = Math.max(value.lastIndexOf('/'), value.lastIndexOf('\\'));

        if (slash >= 0 && slash + 1 < value.length()) {
            value = value.substring(slash + 1);
        }

        int dot = value.lastIndexOf('.');

        if (dot > 0) {
            value = value.substring(0, dot);
        }

        return cleanText(value);
    }

    private static Charset charsetForEncoding(int encoding) {
        switch (encoding) {
            case 1:
                return Charset.forName("UTF-16");

            case 2:
                return Charset.forName("UTF-16BE");

            case 3:
                return StandardCharsets.UTF_8;

            case 0:
            default:
                return StandardCharsets.ISO_8859_1;
        }
    }

    private static boolean isId3Header(@NonNull byte[] bytes, int offset) {
        if (offset < 0 || offset + 10 > bytes.length) {
            return false;
        }

        int major = bytes[offset + 3] & 0xFF;

        return bytes[offset] == 'I'
                && bytes[offset + 1] == 'D'
                && bytes[offset + 2] == '3'
                && major >= 2
                && major <= 4
                && (bytes[offset + 4] & 0xFF) < 0xFF
                && (bytes[offset + 6] & 0x80) == 0
                && (bytes[offset + 7] & 0x80) == 0
                && (bytes[offset + 8] & 0x80) == 0
                && (bytes[offset + 9] & 0x80) == 0;
    }

    private static int id3TotalSize(@NonNull byte[] bytes, int offset) {
        int bodySize = syncSafeToInt(bytes, offset + 6);
        int footer = ((bytes[offset + 5] & 0x10) != 0) ? 10 : 0;
        return 10 + bodySize + footer;
    }

    private static int syncSafeToInt(@NonNull byte[] bytes, int offset) {
        if (offset + 4 > bytes.length) {
            return 0;
        }

        return ((bytes[offset] & 0x7F) << 21)
                | ((bytes[offset + 1] & 0x7F) << 14)
                | ((bytes[offset + 2] & 0x7F) << 7)
                | (bytes[offset + 3] & 0x7F);
    }

    private static String ascii(@NonNull byte[] bytes, int offset, int length) {
        return new String(bytes, offset, length, StandardCharsets.ISO_8859_1);
    }

    private static int readInt(@NonNull byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 24)
                | ((data[offset + 1] & 0xFF) << 16)
                | ((data[offset + 2] & 0xFF) << 8)
                | (data[offset + 3] & 0xFF);
    }

    private static int readUnsignedShort(@NonNull byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
    }

    private static long readUnsignedInt(@NonNull byte[] data, int offset) {
        return ((long) readInt(data, offset)) & 0xFFFFFFFFL;
    }

    private static int fourCc(@NonNull String value) {
        return (value.charAt(0) << 24)
                | (value.charAt(1) << 16)
                | (value.charAt(2) << 8)
                | value.charAt(3);
    }

    private static double readIeeeExtended80(@NonNull byte[] data, int offset) {
        int exponent = ((data[offset] & 0x7F) << 8) | (data[offset + 1] & 0xFF);

        if (exponent == 0) {
            return 0.0;
        }

        boolean negative = (data[offset] & 0x80) != 0;
        long highMantissa = readUnsignedInt(data, offset + 2);
        long lowMantissa = readUnsignedInt(data, offset + 6);
        double mantissa = highMantissa * 4294967296.0 + lowMantissa;
        double value = Math.scalb(mantissa, exponent - 16383 - 63);

        return negative ? -value : value;
    }

    private static final class Builder {
        @Nullable
        String title;
        @Nullable
        String artist;
        @Nullable
        String albumArtist;
        @Nullable
        String album;
        @Nullable
        String genre;
        @Nullable
        String releaseDate;
        @Nullable
        String comment;
        @Nullable
        byte[] artwork;
        int sampleRate;
        int bitDepth;
        int channels;
        long durationMs;

        boolean hasData() {
            return title != null
                    || artist != null
                    || albumArtist != null
                    || album != null
                    || genre != null
                    || releaseDate != null
                    || comment != null
                    || artwork != null
                    || sampleRate > 0
                    || bitDepth > 0
                    || channels > 0
                    || durationMs > 0;
        }

        Metadata build() {
            return new Metadata(
                    title,
                    artist,
                    albumArtist,
                    album,
                    genre,
                    releaseDate,
                    artwork,
                    sampleRate,
                    bitDepth,
                    channels,
                    durationMs);
        }
    }
}
