package com.arkplayer.extractor;

import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Locale;







public final class MatroskaMetadataExtractor {

    private static final String TAG = "MatroskaMetadata";

    private static final long UNKNOWN_SIZE = -1L;
    private static final int MAX_ARTWORK_BYTES = 10 * 1024 * 1024;
    private static final long MAX_SCAN_FALLBACK_BYTES = 4L * 1024L * 1024L;

    private static final long ID_EBML = 0x1A45DFA3L;
    private static final long ID_SEGMENT = 0x18538067L;
    private static final long ID_SEEK_HEAD = 0x114D9B74L;
    private static final long ID_SEEK = 0x4DBBL;
    private static final long ID_SEEK_ID = 0x53ABL;
    private static final long ID_SEEK_POSITION = 0x53ACL;
    private static final long ID_INFO = 0x1549A966L;
    private static final long ID_TIMESTAMP_SCALE = 0x2AD7B1L;
    private static final long ID_DURATION = 0x4489L;
    private static final long ID_TAGS = 0x1254C367L;
    private static final long ID_TAG = 0x7373L;
    private static final long ID_SIMPLE_TAG = 0x67C8L;
    private static final long ID_TAG_NAME = 0x45A3L;
    private static final long ID_TAG_STRING = 0x4487L;
    private static final long ID_TAG_BINARY = 0x4485L;
    private static final long ID_ATTACHMENTS = 0x1941A469L;
    private static final long ID_ATTACHED_FILE = 0x61A7L;
    private static final long ID_FILE_DESCRIPTION = 0x467EL;
    private static final long ID_FILE_NAME = 0x466EL;
    private static final long ID_FILE_MIME_TYPE = 0x4660L;
    private static final long ID_FILE_DATA = 0x465CL;

    public static final class MatroskaMeta {
        @Nullable
        public final String title;
        @Nullable
        public final String artist;
        @Nullable
        public final String albumArtist;
        @Nullable
        public final String album;
        @Nullable
        public final byte[] artwork;
        @Nullable
        public final String genre;
        @Nullable
        public final String releaseDate;
        public final long durationMs;

        private MatroskaMeta(@NonNull Accumulator acc, @NonNull String fileName) {
            this.title = emptyToNull(acc.title);
            this.artist = emptyToNull(acc.artist);
            this.albumArtist = emptyToNull(acc.albumArtist);
            this.album = emptyToNull(acc.album);
            this.artwork = acc.artwork;
            this.genre = emptyToNull(acc.genre);
            this.releaseDate = emptyToNull(acc.releaseDate);
            this.durationMs = acc.durationMs;
        }

        public boolean hasUsefulTextOrArtwork() {
            return title != null ||
                    artist != null ||
                    albumArtist != null ||
                    album != null ||
                    artwork != null ||
                    genre != null ||
                    releaseDate != null;
        }
    }

    @Nullable
    public static MatroskaMeta merge(
            @Nullable MatroskaMeta primary,
            @Nullable MatroskaMeta fallback,
            @NonNull String fileName) {
        if (primary == null) {
            return fallback;
        }

        if (fallback == null) {
            return primary;
        }

        Accumulator acc = new Accumulator();

        acc.title = primary.title != null ? primary.title : fallback.title;
        acc.artist = primary.artist != null ? primary.artist : fallback.artist;
        acc.albumArtist = primary.albumArtist != null ? primary.albumArtist : fallback.albumArtist;
        acc.album = primary.album != null ? primary.album : fallback.album;
        acc.genre = primary.genre != null ? primary.genre : fallback.genre;
        acc.releaseDate = primary.releaseDate != null ? primary.releaseDate : fallback.releaseDate;
        acc.artwork = primary.artwork != null ? primary.artwork : fallback.artwork;
        acc.artworkScore = acc.artwork != null ? 1 : Integer.MIN_VALUE;
        acc.durationMs = primary.durationMs > 0 ? primary.durationMs : fallback.durationMs;

        MatroskaMeta merged = new MatroskaMeta(acc, fileName);
        return merged.hasUsefulTextOrArtwork() || merged.durationMs > 0 ? merged : null;
    }

    private final Context context;

    public MatroskaMetadataExtractor(@NonNull Context context) {
        this.context = context.getApplicationContext();
    }

    @Nullable
    public MatroskaMeta read(@NonNull Uri uri, @NonNull String fileName) {
        ParcelFileDescriptor pfd = null;
        FileInputStream fis = null;
        FileChannel channel = null;

        try {
            pfd = context.getContentResolver().openFileDescriptor(uri, "r");
            if (pfd == null) {
                return null;
            }

            fis = new FileInputStream(pfd.getFileDescriptor());
            channel = fis.getChannel();

            long fileSize = pfd.getStatSize();
            if (fileSize <= 0) {
                fileSize = channel.size();
            }

            if (fileSize <= 0) {
                return null;
            }

            ChannelSource source = new ChannelSource(channel, fileSize);
            return parseSource(source, fileName);
        } catch (Exception e) {
            Log.w(TAG, "Falha ao ler MKA local: " + e.getMessage(), e);
            return null;
        } finally {
            try {
                if (channel != null) channel.close();
            } catch (Exception ignored) {
            }

            try {
                if (fis != null) fis.close();
            } catch (Exception ignored) {
            }

            try {
                if (pfd != null) pfd.close();
            } catch (Exception ignored) {
            }
        }
    }

    @Nullable
    public static MatroskaMeta parseBytes(@Nullable byte[] data, @NonNull String fileName) {
        if (data == null || data.length < 16) {
            return null;
        }

        try {
            return parseSource(new ByteArraySource(data), fileName);
        } catch (Exception e) {
            Log.w(TAG, "Falha ao ler bytes MKA: " + e.getMessage(), e);
            return null;
        }
    }

    @Nullable
    public String saveArtworkToCache(@Nullable byte[] artwork, @NonNull Uri sourceUri, @Nullable String albumName) {
        if (artwork == null || artwork.length == 0) {
            return null;
        }

        String cacheKey = sha1(sourceUri.toString() + (albumName != null ? albumName : ""));
        File cacheDir = new File(context.getCacheDir(), "mka_artwork");

        if (!cacheDir.exists() && !cacheDir.mkdirs()) {
            Log.w(TAG, "Nao foi possivel criar cache de artwork MKA.");
            return null;
        }

        File coverFile = new File(cacheDir, cacheKey + imageExtension(artwork));

        if (coverFile.exists() && coverFile.length() > 0) {
            return coverFile.getAbsolutePath();
        }

        try (FileOutputStream fos = new FileOutputStream(coverFile)) {
            fos.write(artwork);
            return coverFile.getAbsolutePath();
        } catch (Exception e) {
            Log.e(TAG, "Erro ao salvar artwork MKA: " + e.getMessage(), e);
            return null;
        }
    }

    @Nullable
    private static MatroskaMeta parseSource(@NonNull Source source, @NonNull String fileName) throws IOException {
        Accumulator acc = new Accumulator();
        long limit = source.length();
        long position = 0L;

        while (position < limit) {
            ElementHeader header = readElementHeader(source, position, limit);
            if (header == null) {
                break;
            }

            long contentEnd = header.contentEnd(limit);

            if (header.id == ID_SEGMENT) {
                parseSegment(source, header.dataStart, contentEnd, acc);
                break;
            }

            if (header.id == ID_TAGS) {
                parseTags(source, header.dataStart, contentEnd, acc);
            } else if (header.id == ID_ATTACHMENTS) {
                parseAttachments(source, header.dataStart, contentEnd, acc);
            } else if (header.id == ID_INFO) {
                parseInfo(source, header.dataStart, contentEnd, acc);
            }

            long next = header.nextPosition(limit);
            if (next <= position) {
                break;
            }
            position = next;
        }

        if (source.length() <= MAX_SCAN_FALLBACK_BYTES && acc.artwork == null) {
            scanForDetachedMetadata(source, acc);
        }

        MatroskaMeta meta = new MatroskaMeta(acc, fileName);
        return meta.hasUsefulTextOrArtwork() || meta.durationMs > 0 ? meta : null;
    }

    private static void parseSegment(
            @NonNull Source source,
            long start,
            long limit,
            @NonNull Accumulator acc) throws IOException {
        long position = start;

        while (position < limit) {
            ElementHeader header = readElementHeader(source, position, limit);
            if (header == null) {
                break;
            }

            long contentEnd = header.contentEnd(limit);

            if (header.id == ID_TAGS) {
                parseTags(source, header.dataStart, contentEnd, acc);
            } else if (header.id == ID_ATTACHMENTS) {
                parseAttachments(source, header.dataStart, contentEnd, acc);
            } else if (header.id == ID_INFO) {
                parseInfo(source, header.dataStart, contentEnd, acc);
            } else if (header.id == ID_SEEK_HEAD) {
                parseSeekHead(source, header.dataStart, contentEnd, start, limit, acc);
            }

            long next = header.nextPosition(limit);
            if (next <= position) {
                break;
            }
            position = next;
        }
    }

    private static void parseSeekHead(
            @NonNull Source source,
            long start,
            long limit,
            long segmentDataStart,
            long segmentLimit,
            @NonNull Accumulator acc) throws IOException {
        long position = start;

        while (position < limit) {
            ElementHeader header = readElementHeader(source, position, limit);
            if (header == null) {
                break;
            }

            if (header.id == ID_SEEK) {
                parseSeekEntry(source, header.dataStart, header.contentEnd(limit), segmentDataStart, segmentLimit, acc);
            }

            long next = header.nextPosition(limit);
            if (next <= position) {
                break;
            }
            position = next;
        }
    }

    private static void parseSeekEntry(
            @NonNull Source source,
            long start,
            long limit,
            long segmentDataStart,
            long segmentLimit,
            @NonNull Accumulator acc) throws IOException {
        long position = start;
        long targetId = 0L;
        long targetPosition = -1L;

        while (position < limit) {
            ElementHeader header = readElementHeader(source, position, limit);
            if (header == null) {
                break;
            }

            if (header.id == ID_SEEK_ID) {
                byte[] idBytes = readBytesIfComplete(source, header, 8);
                if (idBytes != null) {
                    targetId = elementIdFromBytes(idBytes);
                }
            } else if (header.id == ID_SEEK_POSITION) {
                targetPosition = readUnsignedInteger(source, header);
            }

            long next = header.nextPosition(limit);
            if (next <= position) {
                break;
            }
            position = next;
        }

        if (targetId == 0L || targetPosition < 0L) {
            return;
        }

        long absolutePosition = segmentDataStart + targetPosition;
        if (absolutePosition < segmentDataStart || absolutePosition >= source.length()) {
            return;
        }

        ElementHeader targetHeader = readElementHeader(source, absolutePosition, source.length());
        if (targetHeader == null || targetHeader.id != targetId) {
            return;
        }

        parseKnownMetadataElement(source, targetHeader, segmentLimit, acc);
    }

    private static void scanForDetachedMetadata(
            @NonNull Source source,
            @NonNull Accumulator acc) throws IOException {
        long limit = source.length();
        long position = 0L;

        while (position + 4L < limit) {
            int firstByte = source.readByte(position);
            if (firstByte != 0x12 && firstByte != 0x15 && firstByte != 0x19) {
                position++;
                continue;
            }

            ElementHeader header = readElementHeader(source, position, limit);
            if (header == null) {
                position++;
                continue;
            }

            if (parseKnownMetadataElement(source, header, limit, acc)) {
                long next = header.nextPosition(limit);
                position = next > position ? next : position + 1L;
            } else {
                position++;
            }
        }
    }

    private static boolean parseKnownMetadataElement(
            @NonNull Source source,
            @NonNull ElementHeader header,
            long limit,
            @NonNull Accumulator acc) throws IOException {
        long contentEnd = header.contentEnd(limit);

        if (header.id == ID_TAGS) {
            parseTags(source, header.dataStart, contentEnd, acc);
            return true;
        }

        if (header.id == ID_ATTACHMENTS) {
            parseAttachments(source, header.dataStart, contentEnd, acc);
            return true;
        }

        if (header.id == ID_INFO) {
            parseInfo(source, header.dataStart, contentEnd, acc);
            return true;
        }

        return false;
    }

    private static void parseInfo(
            @NonNull Source source,
            long start,
            long limit,
            @NonNull Accumulator acc) throws IOException {
        long position = start;
        long timeScale = 1_000_000L;
        Double duration = null;

        while (position < limit) {
            ElementHeader header = readElementHeader(source, position, limit);
            if (header == null) {
                break;
            }

            if (header.id == ID_TIMESTAMP_SCALE) {
                long value = readUnsignedInteger(source, header);
                if (value > 0) {
                    timeScale = value;
                }
            } else if (header.id == ID_DURATION) {
                duration = readFloat(source, header);
            }

            long next = header.nextPosition(limit);
            if (next <= position) {
                break;
            }
            position = next;
        }

        if (duration != null && duration > 0.0) {
            acc.durationMs = (long) ((duration * timeScale) / 1_000_000.0);
        }
    }

    private static void parseTags(
            @NonNull Source source,
            long start,
            long limit,
            @NonNull Accumulator acc) throws IOException {
        long position = start;

        while (position < limit) {
            ElementHeader header = readElementHeader(source, position, limit);
            if (header == null) {
                break;
            }

            long contentEnd = header.contentEnd(limit);

            if (header.id == ID_TAG || header.id == ID_SIMPLE_TAG) {
                parseTagContainer(source, header.dataStart, contentEnd, acc);
            }

            long next = header.nextPosition(limit);
            if (next <= position) {
                break;
            }
            position = next;
        }
    }

    private static void parseTagContainer(
            @NonNull Source source,
            long start,
            long limit,
            @NonNull Accumulator acc) throws IOException {
        long position = start;

        while (position < limit) {
            ElementHeader header = readElementHeader(source, position, limit);
            if (header == null) {
                break;
            }

            if (header.id == ID_SIMPLE_TAG) {
                parseSimpleTag(source, header.dataStart, header.contentEnd(limit), acc);
            }

            long next = header.nextPosition(limit);
            if (next <= position) {
                break;
            }
            position = next;
        }
    }

    private static void parseSimpleTag(
            @NonNull Source source,
            long start,
            long limit,
            @NonNull Accumulator acc) throws IOException {
        long position = start;
        String tagName = null;
        String tagValue = null;
        byte[] tagBinary = null;

        while (position < limit) {
            ElementHeader header = readElementHeader(source, position, limit);
            if (header == null) {
                break;
            }

            long contentEnd = header.contentEnd(limit);

            if (header.id == ID_TAG_NAME) {
                tagName = readString(source, header);
            } else if (header.id == ID_TAG_STRING) {
                tagValue = readString(source, header);
            } else if (header.id == ID_TAG_BINARY) {
                tagBinary = readBytesIfComplete(source, header, MAX_ARTWORK_BYTES);
            } else if (header.id == ID_SIMPLE_TAG) {
                parseSimpleTag(source, header.dataStart, contentEnd, acc);
            }

            long next = header.nextPosition(limit);
            if (next <= position) {
                break;
            }
            position = next;
        }

        if (tagName != null && tagValue != null) {
            acc.putTag(tagName, tagValue);

            byte[] stringArtwork = decodeArtworkTagValue(tagName, tagValue);
            if (stringArtwork != null) {
                acc.putArtwork(stringArtwork, null, tagName);
            }
        }

        if (tagName != null && tagBinary != null && isArtworkTag(tagName)) {
            byte[] binaryArtwork = decodeArtworkBytes(tagBinary);
            if (binaryArtwork != null) {
                acc.putArtwork(binaryArtwork, null, tagName);
            }
        }
    }

    private static void parseAttachments(
            @NonNull Source source,
            long start,
            long limit,
            @NonNull Accumulator acc) throws IOException {
        long position = start;

        while (position < limit) {
            ElementHeader header = readElementHeader(source, position, limit);
            if (header == null) {
                break;
            }

            if (header.id == ID_ATTACHED_FILE) {
                parseAttachedFile(source, header.dataStart, header.contentEnd(limit), acc);
            }

            long next = header.nextPosition(limit);
            if (next <= position) {
                break;
            }
            position = next;
        }
    }

    private static void parseAttachedFile(
            @NonNull Source source,
            long start,
            long limit,
            @NonNull Accumulator acc) throws IOException {
        long position = start;
        String fileDescription = null;
        String fileName = null;
        String fileMimeType = null;
        byte[] fileData = null;

        while (position < limit) {
            ElementHeader header = readElementHeader(source, position, limit);
            if (header == null) {
                break;
            }

            if (header.id == ID_FILE_DESCRIPTION) {
                fileDescription = readString(source, header);
            } else if (header.id == ID_FILE_NAME) {
                fileName = readString(source, header);
            } else if (header.id == ID_FILE_MIME_TYPE) {
                fileMimeType = readString(source, header);
            } else if (header.id == ID_FILE_DATA) {
                fileData = readBytesIfComplete(source, header, MAX_ARTWORK_BYTES);
            }

            long next = header.nextPosition(limit);
            if (next <= position) {
                break;
            }
            position = next;
        }

        if (fileData != null && isImageAttachment(fileMimeType, fileName, fileDescription, fileData)) {
            acc.putAttachmentArtwork(fileData, fileMimeType, fileName, fileDescription);
        }
    }

    @Nullable
    private static ElementHeader readElementHeader(
            @NonNull Source source,
            long position,
            long limit) throws IOException {
        if (position >= limit) {
            return null;
        }

        Vint id = readVint(source, position, limit, true);
        if (id == null) {
            return null;
        }

        Vint size = readVint(source, position + id.length, limit, false);
        if (size == null) {
            return null;
        }

        long dataStart = position + id.length + size.length;
        if (dataStart > limit) {
            return null;
        }

        return new ElementHeader(id.value, size.value, position, dataStart);
    }

    @Nullable
    private static Vint readVint(
            @NonNull Source source,
            long position,
            long limit,
            boolean isId) throws IOException {
        if (position >= limit) {
            return null;
        }

        int first = source.readByte(position);
        if (first <= 0) {
            return null;
        }

        int mask = 0x80;
        int length = 1;

        while ((first & mask) == 0) {
            mask >>= 1;
            length++;
            if (length > 8 || mask == 0) {
                return null;
            }
        }

        if (position + length > limit) {
            return null;
        }

        long value;

        if (isId) {
            value = first & 0xFFL;
        } else {
            value = first & (mask - 1L);
        }

        for (int i = 1; i < length; i++) {
            value = (value << 8) | (source.readByte(position + i) & 0xFFL);
        }

        if (!isId) {
            long unknown = (1L << (7 * length)) - 1L;
            if (value == unknown) {
                value = UNKNOWN_SIZE;
            }
        }

        return new Vint(value, length);
    }

    private static long readUnsignedInteger(@NonNull Source source, @NonNull ElementHeader header) throws IOException {
        if (header.size <= 0 || header.size > 8 || !header.isComplete(source.length())) {
            return 0L;
        }

        byte[] data = source.readBytes(header.dataStart, (int) header.size);
        long value = 0L;

        for (byte datum : data) {
            value = (value << 8) | (datum & 0xFFL);
        }

        return value;
    }

    @Nullable
    private static Double readFloat(@NonNull Source source, @NonNull ElementHeader header) throws IOException {
        if (!header.isComplete(source.length())) {
            return null;
        }

        if (header.size == 4) {
            byte[] data = source.readBytes(header.dataStart, 4);
            return (double) ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN).getFloat();
        }

        if (header.size == 8) {
            byte[] data = source.readBytes(header.dataStart, 8);
            return ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN).getDouble();
        }

        return null;
    }

    @Nullable
    private static String readString(@NonNull Source source, @NonNull ElementHeader header) throws IOException {
        if (header.size <= 0 || header.size > 512 * 1024 || !header.isComplete(source.length())) {
            return null;
        }

        byte[] data = source.readBytes(header.dataStart, (int) header.size);
        int length = data.length;

        while (length > 0 && data[length - 1] == 0) {
            length--;
        }

        if (length <= 0) {
            return null;
        }

        return emptyToNull(new String(data, 0, length, StandardCharsets.UTF_8).trim());
    }

    @Nullable
    private static byte[] readBytesIfComplete(
            @NonNull Source source,
            @NonNull ElementHeader header,
            int maxBytes) throws IOException {
        if (header.size <= 0 || header.size > maxBytes || !header.isComplete(source.length())) {
            return null;
        }

        return source.readBytes(header.dataStart, (int) header.size);
    }

    private static boolean isArtworkTag(@NonNull String tagName) {
        String normalized = normalizeTagName(tagName);
        return normalized.contains("COVER") ||
                normalized.contains("ALBUMART") ||
                normalized.contains("ARTWORK") ||
                normalized.contains("PICTURE") ||
                normalized.equals("METADATA_BLOCK_PICTURE");
    }

    private static boolean isImageAttachment(
            @Nullable String mimeType,
            @Nullable String fileName,
            @Nullable String description,
            @Nullable byte[] data) {
        String mime = mimeType == null ? "" : mimeType.toLowerCase(Locale.US);
        String name = fileName == null ? "" : fileName.toLowerCase(Locale.US);
        String desc = description == null ? "" : description.toLowerCase(Locale.US);

        return mime.startsWith("image/") ||
                name.endsWith(".jpg") ||
                name.endsWith(".jpeg") ||
                name.endsWith(".png") ||
                name.endsWith(".webp") ||
                desc.contains("cover") ||
                desc.contains("front") ||
                isImageBytes(data);
    }

    @Nullable
    private static byte[] decodeArtworkTagValue(@NonNull String tagName, @NonNull String tagValue) {
        if (!isArtworkTag(tagName)) {
            return null;
        }

        String value = tagValue.trim();
        int commaIndex = value.indexOf(',');

        if (value.regionMatches(true, 0, "data:image/", 0, 11) && commaIndex >= 0) {
            value = value.substring(commaIndex + 1);
        }

        try {
            byte[] decoded = Base64.getMimeDecoder().decode(value);
            return decodeArtworkBytes(decoded);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    @Nullable
    private static byte[] decodeArtworkBytes(@Nullable byte[] data) {
        if (data == null || data.length == 0) {
            return null;
        }

        if (isImageBytes(data)) {
            return data;
        }

        return decodeFlacPictureBlock(data);
    }

    @Nullable
    private static byte[] decodeFlacPictureBlock(@NonNull byte[] data) {
        if (data.length < 32) {
            return null;
        }

        int position = 4;
        int mimeLength = readUInt32AsInt(data, position);
        position += 4;

        if (mimeLength < 0 || position + mimeLength + 4 > data.length) {
            return null;
        }

        position += mimeLength;
        int descriptionLength = readUInt32AsInt(data, position);
        position += 4;

        if (descriptionLength < 0 || position + descriptionLength + 20 > data.length) {
            return null;
        }

        position += descriptionLength;
        position += 16;

        int imageLength = readUInt32AsInt(data, position);
        position += 4;

        if (imageLength <= 0 || position + imageLength > data.length) {
            return null;
        }

        byte[] image = new byte[imageLength];
        System.arraycopy(data, position, image, 0, imageLength);

        return isImageBytes(image) ? image : null;
    }

    private static boolean isImageBytes(@Nullable byte[] data) {
        if (data == null || data.length < 8) {
            return false;
        }

        return ((data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8) ||
                (data[0] == (byte) 0x89 &&
                        data[1] == 0x50 &&
                        data[2] == 0x4E &&
                        data[3] == 0x47) ||
                (data[0] == 'G' && data[1] == 'I' && data[2] == 'F') ||
                (data[0] == 'R' &&
                        data[1] == 'I' &&
                        data[2] == 'F' &&
                        data[3] == 'F' &&
                        data.length >= 12 &&
                        data[8] == 'W' &&
                        data[9] == 'E' &&
                        data[10] == 'B' &&
                        data[11] == 'P');
    }

    private static String imageExtension(@Nullable byte[] data) {
        if (data == null || data.length < 12) {
            return ".jpg";
        }

        if (data[0] == (byte) 0x89 &&
                data[1] == 0x50 &&
                data[2] == 0x4E &&
                data[3] == 0x47) {
            return ".png";
        }

        if (data[0] == 'G' && data[1] == 'I' && data[2] == 'F') {
            return ".gif";
        }

        if (data[0] == 'R' &&
                data[1] == 'I' &&
                data[2] == 'F' &&
                data[3] == 'F' &&
                data[8] == 'W' &&
                data[9] == 'E' &&
                data[10] == 'B' &&
                data[11] == 'P') {
            return ".webp";
        }

        return ".jpg";
    }

    private static int artworkScore(@Nullable String fileName, @Nullable String description, @Nullable String tagName) {
        String joined =
                ((fileName == null ? "" : fileName) + " " +
                        (description == null ? "" : description) + " " +
                        (tagName == null ? "" : tagName))
                        .toLowerCase(Locale.US);

        int score = 1;

        if (joined.contains("front")) score += 5;
        if (joined.contains("cover")) score += 5;
        if (joined.contains("folder")) score += 4;
        if (joined.contains("album")) score += 3;
        if (joined.contains("back")) score -= 2;
        if (joined.contains("disc")) score -= 1;

        return score;
    }

    @Nullable
    private static String emptyToNull(@Nullable String value) {
        if (value == null) {
            return null;
        }

        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static long elementIdFromBytes(@NonNull byte[] data) {
        long value = 0L;

        for (byte datum : data) {
            value = (value << 8) | (datum & 0xFFL);
        }

        return value;
    }

    private static int readUInt32AsInt(@NonNull byte[] data, int offset) {
        if (offset < 0 || offset + 4 > data.length) {
            return -1;
        }

        long value = ((data[offset] & 0xFFL) << 24) |
                ((data[offset + 1] & 0xFFL) << 16) |
                ((data[offset + 2] & 0xFFL) << 8) |
                (data[offset + 3] & 0xFFL);

        return value <= Integer.MAX_VALUE ? (int) value : -1;
    }

    private static String normalizeTagName(@NonNull String tagName) {
        return tagName
                .trim()
                .replace('-', '_')
                .replace(' ', '_')
                .toUpperCase(Locale.US);
    }

    private static String sha1(@NonNull String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] digest = md.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();

            for (byte b : digest) {
                sb.append(String.format(Locale.US, "%02x", b));
            }

            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            return String.valueOf(value.hashCode());
        }
    }

    private interface Source {
        long length();

        int readByte(long position) throws IOException;

        byte[] readBytes(long position, int length) throws IOException;
    }

    private static final class ByteArraySource implements Source {
        private final byte[] data;

        ByteArraySource(@NonNull byte[] data) {
            this.data = data;
        }

        @Override
        public long length() {
            return data.length;
        }

        @Override
        public int readByte(long position) {
            if (position < 0 || position >= data.length) {
                return -1;
            }

            return data[(int) position] & 0xFF;
        }

        @Override
        public byte[] readBytes(long position, int length) {
            byte[] out = new byte[length];
            System.arraycopy(data, (int) position, out, 0, length);
            return out;
        }
    }

    private static final class ChannelSource implements Source {
        private final FileChannel channel;
        private final long length;

        ChannelSource(@NonNull FileChannel channel, long length) {
            this.channel = channel;
            this.length = length;
        }

        @Override
        public long length() {
            return length;
        }

        @Override
        public int readByte(long position) throws IOException {
            ByteBuffer buffer = ByteBuffer.allocate(1);
            int read = channel.read(buffer, position);

            if (read != 1) {
                return -1;
            }

            return buffer.array()[0] & 0xFF;
        }

        @Override
        public byte[] readBytes(long position, int length) throws IOException {
            ByteBuffer buffer = ByteBuffer.allocate(length);
            long readPosition = position;

            while (buffer.hasRemaining()) {
                int read = channel.read(buffer, readPosition);
                if (read < 0) {
                    break;
                }
                if (read == 0) {
                    break;
                }
                readPosition += read;
            }

            return buffer.array();
        }
    }

    private static final class ElementHeader {
        final long id;
        final long size;
        final long start;
        final long dataStart;

        ElementHeader(long id, long size, long start, long dataStart) {
            this.id = id;
            this.size = size;
            this.start = start;
            this.dataStart = dataStart;
        }

        long contentEnd(long limit) {
            if (size == UNKNOWN_SIZE) {
                return limit;
            }

            if (dataStart > Long.MAX_VALUE - size) {
                return limit;
            }

            return Math.min(dataStart + size, limit);
        }

        long nextPosition(long limit) {
            return contentEnd(limit);
        }

        boolean isComplete(long sourceLength) {
            return size != UNKNOWN_SIZE &&
                    size >= 0 &&
                    dataStart <= Long.MAX_VALUE - size &&
                    dataStart + size <= sourceLength;
        }
    }

    private static final class Vint {
        final long value;
        final int length;

        Vint(long value, int length) {
            this.value = value;
            this.length = length;
        }
    }

    private static final class Accumulator {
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
        byte[] artwork;
        int artworkScore = Integer.MIN_VALUE;
        long durationMs;

        void putTag(@NonNull String rawName, @NonNull String rawValue) {
            String name = normalizeTagName(rawName);
            String value = emptyToNull(rawValue);

            if (value == null) {
                return;
            }

            switch (name) {
                case "TITLE":
                    if (title == null) title = value;
                    break;

                case "ARTIST":
                case "ARTISTS":
                case "LEAD_PERFORMER":
                case "PERFORMER":
                    if (artist == null) artist = value;
                    break;

                case "ALBUMARTIST":
                case "ALBUM_ARTIST":
                case "ALBUM_ARTISTS":
                case "ALBUMARTISTSORT":
                case "ALBUM_ARTIST_SORT":
                case "BAND":
                case "ENSEMBLE":
                    if (albumArtist == null) albumArtist = value;
                    break;

                case "ALBUM":
                    if (album == null) album = value;
                    break;

                case "GENRE":
                    if (genre == null) genre = value;
                    break;

                case "DATE":
                case "YEAR":
                case "RELEASEDATE":
                case "RELEASE_DATE":
                case "DATE_RELEASED":
                case "DATE_RECORDED":
                case "ORIGINALDATE":
                case "ORIGINAL_DATE":
                case "RELEASEYEAR":
                case "RELEASE_YEAR":
                    if (releaseDate == null) releaseDate = value;
                    break;

                default:
                    break;
            }
        }

        void putAttachmentArtwork(
                @NonNull byte[] data,
                @Nullable String mimeType,
                @Nullable String fileName,
                @Nullable String description) {
            int score = artworkScore(fileName, description, null);

            if (artwork == null || score > artworkScore) {
                artwork = data;
                artworkScore = score;
            }
        }

        void putArtwork(@NonNull byte[] data, @Nullable String mimeType, @Nullable String tagName) {
            int score = artworkScore(null, null, tagName);

            if (artwork == null || score > artworkScore) {
                artwork = data;
                artworkScore = score;
            }
        }
    }
}
