package com.arkplayer.extractor;

import android.content.Context;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.jaudiotagger.audio.AudioFile;
import org.jaudiotagger.audio.AudioFileIO;
import org.jaudiotagger.tag.FieldKey;
import org.jaudiotagger.tag.Tag;
import org.jaudiotagger.tag.images.Artwork;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Locale;











public final class DsdMetadataExtractor {

    private static final String TAG = "DsdMetadataExtractor";

    private static final int MAX_TAG_BYTES = 10 * 1024 * 1024;
    private static final int MAX_HEADER_BYTES = 4096;

    public static final class DsdMeta {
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
        public final int sourceSampleRate;
        public final long durationMs;

        public DsdMeta(
                @Nullable String title,
                @Nullable String artist,
                @Nullable String albumArtist,
                @Nullable String album,
                @Nullable byte[] artwork,
                @Nullable String genre,
                @Nullable String releaseDate,
                int sourceSampleRate,
                long durationMs) {
            this.title = emptyToNull(title);
            this.artist = emptyToNull(artist);
            this.albumArtist = emptyToNull(albumArtist);
            this.album = emptyToNull(album);
            this.artwork = artwork;
            this.genre = emptyToNull(genre);
            this.releaseDate = emptyToNull(releaseDate);
            this.sourceSampleRate = sourceSampleRate;
            this.durationMs = durationMs;
        }

        public DsdMeta withTechnicalInfo(int sampleRate, long durationMs) {
            return new DsdMeta(
                    title,
                    artist,
                    albumArtist,
                    album,
                    artwork,
                    genre,
                    releaseDate,
                    sampleRate > 0 ? sampleRate : sourceSampleRate,
                    durationMs > 0 ? durationMs : this.durationMs);
        }

        public boolean hasUsefulTextOrArtwork() {
            return title != null ||
                    artist != null ||
                    albumArtist != null ||
                    album != null ||
                    artwork != null;
        }
    }

    private final Context context;

    public DsdMetadataExtractor(@NonNull Context context) {
        this.context = context.getApplicationContext();
    }




    @Nullable
    public DsdMeta read(@NonNull Uri uri, @NonNull String fileName) {
        String ext = getExtension(fileName);

        if (!ext.equals("dsf") && !ext.equals("dff") && !ext.equals("dsd")) {
            return null;
        }

        android.os.ParcelFileDescriptor pfd = null;
        FileInputStream fis = null;
        FileChannel channel = null;

        try {
            pfd = context.getContentResolver().openFileDescriptor(uri, "r");
            if (pfd == null)
                return null;

            fis = new FileInputStream(pfd.getFileDescriptor());
            channel = fis.getChannel();

            long fileSize = pfd.getStatSize();
            if (fileSize <= 0) {
                fileSize = channel.size();
            }

            DsdMeta meta;

            if (ext.equals("dsf") || ext.equals("dsd")) {
                meta = readDsf(channel, fileSize, uri, fileName);
            } else {
                meta = readDff(channel, fileSize, uri, fileName);
            }

            if (meta != null) {
                return meta;
            }

            return new DsdMeta(
                    stripExtension(fileName),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    0,
                    0L);

        } catch (Exception e) {
            Log.e(TAG, "Erro na extração DSD: " + e.getMessage(), e);
            return null;
        } finally {
            try {
                if (channel != null)
                    channel.close();
            } catch (Exception ignored) {
            }

            try {
                if (fis != null)
                    fis.close();
            } catch (Exception ignored) {
            }

            try {
                if (pfd != null)
                    pfd.close();
            } catch (Exception ignored) {
            }
        }
    }




    @Nullable
    public String saveArtworkToCache(@Nullable byte[] artwork, @NonNull Uri sourceUri, @Nullable String albumName) {
        if (artwork == null || artwork.length == 0)
            return null;

        String cacheKey = sha1(sourceUri.toString() + (albumName != null ? albumName : ""));
        File cacheDir = new File(context.getCacheDir(), "dsd_artwork");

        if (!cacheDir.exists() && !cacheDir.mkdirs()) {
            Log.w(TAG, "Não foi possível criar cache de artwork.");
            return null;
        }

        File coverFile = new File(cacheDir, cacheKey + ".jpg");

        if (coverFile.exists() && coverFile.length() > 0) {
            return coverFile.getAbsolutePath();
        }

        try (FileOutputStream fos = new FileOutputStream(coverFile)) {
            fos.write(artwork);
            return coverFile.getAbsolutePath();
        } catch (Exception e) {
            Log.e(TAG, "Erro ao salvar artwork: " + e.getMessage(), e);
            return null;
        }
    }




    @Nullable
    public DsdMeta parseId3Bytes(@Nullable byte[] tagBytes, @NonNull Uri sourceUri, @NonNull String fileName) {
        if (tagBytes == null || tagBytes.length < 10)
            return null;

        byte[] actualTag = tagBytes;

        if (!startsWith(actualTag, "ID3")) {
            DsdMeta found = findId3InBytes(actualTag, sourceUri, fileName);
            if (found != null)
                return found;
            return null;
        }

        int fullSize = id3TotalSize(actualTag, 0);

        if (fullSize > 10 && fullSize <= actualTag.length) {
            actualTag = Arrays.copyOf(actualTag, fullSize);
        }

        DsdMeta meta = parseId3Manually(actualTag);
        if (meta != null && meta.hasUsefulTextOrArtwork()) {
            return meta;
        }

        meta = parseId3WithJAudioTagger(actualTag, fileName);
        if (meta != null && meta.hasUsefulTextOrArtwork()) {
            return meta;
        }

        return parseId3WithMmr(actualTag, sourceUri, fileName);
    }

    public static long readDsfMetadataOffset(@Nullable byte[] header) {
        if (header == null || header.length < 28)
            return 0;
        return readUInt64Le(header, 20);
    }

    public static int readDsfSampleRate(@Nullable byte[] header) {
        if (header == null || header.length < 60)
            return 0;
        return readInt32Le(header, 56);
    }

    public static long readDsfSampleCount(@Nullable byte[] header) {
        if (header == null || header.length < 72)
            return 0;
        return readUInt64Le(header, 64);
    }

    @Nullable
    private DsdMeta readDsf(
            @NonNull FileChannel channel,
            long fileSize,
            @NonNull Uri uri,
            @NonNull String fallbackName) throws IOException {
        byte[] header = readAt(channel, 0, 96);

        if (header == null || !startsWith(header, "DSD ")) {
            DsdMeta fallback = readWithJAudioTagger(uri, fallbackName, "dsf");
            return fallback != null ? fallback : null;
        }

        long metadataOffset = readDsfMetadataOffset(header);
        int sampleRate = readDsfSampleRate(header);
        long sampleCount = readDsfSampleCount(header);

        long durationMs = 0L;
        if (sampleRate > 0 && sampleCount > 0) {
            durationMs = sampleCount * 1000L / sampleRate;
        }

        DsdMeta meta = null;

        if (metadataOffset > 0 && metadataOffset < fileSize) {
            meta = readId3At(channel, metadataOffset, uri, fallbackName);
        }

        if (meta == null) {
            meta = findId3InTail(channel, fileSize, uri, fallbackName);
        }

        if (meta == null) {
            meta = readWithJAudioTagger(uri, fallbackName, "dsf");
        }

        if (meta != null) {
            return meta.withTechnicalInfo(sampleRate, durationMs);
        }

        return new DsdMeta(
                stripExtension(fallbackName),
                null,
                null,
                null,
                null,
                null,
                null,
                sampleRate,
                durationMs);
    }

    @Nullable
    private DsdMeta readDff(
            @NonNull FileChannel channel,
            long fileSize,
            @NonNull Uri uri,
            @NonNull String fallbackName) throws IOException {
        byte[] header = readAt(channel, 0, 12);

        if (header == null || !startsWith(header, "FRM8")) {
            return null;
        }

        int sampleRate = 0;
        int channels = 0;
        long dsdDataBytes = 0L;

        long pos = 12;

        while (pos + 12 <= fileSize) {
            byte[] chunkHeader = readAt(channel, pos, 12);
            if (chunkHeader == null)
                break;

            String id = toAscii(chunkHeader, 0, 4);
            long size = readUInt64Be(chunkHeader, 4);
            long dataStart = pos + 12;
            long next = dataStart + size + (size & 1L);

            if (size < 0 || dataStart > fileSize)
                break;

            if ("PROP".equals(id)) {
                int[] props = readDffSoundProps(channel, dataStart, Math.min(size, fileSize - dataStart));
                sampleRate = props[0];
                channels = props[1];
            } else if ("DSD ".equals(id)) {
                dsdDataBytes = Math.min(size, Math.max(0, fileSize - dataStart));
            } else if ("ID3 ".equals(id) || "ID3".equals(id.trim())) {
                DsdMeta meta = readId3Block(channel, dataStart, Math.min(size, fileSize - dataStart), uri,
                        fallbackName);

                long durationMs = calculateDffDurationMs(dsdDataBytes, sampleRate, channels);
                if (meta != null) {
                    return meta.withTechnicalInfo(sampleRate, durationMs);
                }
            }

            if (next <= pos)
                break;
            pos = next;
        }

        DsdMeta meta = findId3InTail(channel, fileSize, uri, fallbackName);

        if (meta == null) {
            meta = readWithJAudioTagger(uri, fallbackName, "dff");
        }

        long durationMs = calculateDffDurationMs(dsdDataBytes, sampleRate, channels);

        if (meta != null) {
            return meta.withTechnicalInfo(sampleRate, durationMs);
        }

        return new DsdMeta(
                stripExtension(fallbackName),
                null,
                null,
                null,
                null,
                null,
                null,
                sampleRate,
                durationMs);
    }

    private long calculateDffDurationMs(long dsdDataBytes, int sampleRate, int channels) {
        if (dsdDataBytes <= 0 || sampleRate <= 0 || channels <= 0)
            return 0L;

        long samplesPerChannel = (dsdDataBytes * 8L) / channels;
        return samplesPerChannel * 1000L / sampleRate;
    }




    private int[] readDffSoundProps(@NonNull FileChannel channel, long start, long size) throws IOException {
        int sampleRate = 0;
        int channels = 0;

        byte[] propHeader = readAt(channel, start, 4);
        if (propHeader == null)
            return new int[] { 0, 0 };

        String propType = toAscii(propHeader, 0, 4);
        if (!"SND ".equals(propType)) {
            return new int[] { 0, 0 };
        }

        long pos = start + 4;
        long end = start + size;

        while (pos + 12 <= end) {
            byte[] chunkHeader = readAt(channel, pos, 12);
            if (chunkHeader == null)
                break;

            String id = toAscii(chunkHeader, 0, 4);
            long chunkSize = readUInt64Be(chunkHeader, 4);
            long dataStart = pos + 12;

            if (chunkSize < 0 || dataStart > end)
                break;

            if ("FS  ".equals(id) && chunkSize >= 4) {
                byte[] fs = readAt(channel, dataStart, 4);
                if (fs != null) {
                    sampleRate = readInt32Be(fs, 0);
                }
            } else if ("CHNL".equals(id) && chunkSize >= 2) {
                byte[] chnl = readAt(channel, dataStart, (int) Math.min(chunkSize, 64));
                if (chnl != null && chnl.length >= 2) {
                    channels = readUInt16Be(chnl, 0);
                }
            }

            long next = dataStart + chunkSize + (chunkSize & 1L);
            if (next <= pos)
                break;
            pos = next;
        }

        return new int[] { sampleRate, channels };
    }

    @Nullable
    private DsdMeta readWithJAudioTagger(@NonNull Uri uri, @NonNull String fileName, @NonNull String ext) {
        try {
            if ("file".equals(uri.getScheme()) && uri.getPath() != null) {
                File directFile = new File(uri.getPath());
                if (directFile.exists()) {
                    return parseId3WithJAudioTagger(directFile, ext);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "readWithJAudioTagger falhou: " + e.getMessage());
        }

        return null;
    }

    @Nullable
    private DsdMeta parseId3WithJAudioTagger(@NonNull byte[] bytes, @NonNull String fileName) {
        String ext = getExtension(fileName);
        if (ext.isEmpty())
            ext = "dsf";

        File tempFile = null;

        try {
            tempFile = File.createTempFile("dsd_id3_", "." + ext, context.getCacheDir());

            try (FileOutputStream fos = new FileOutputStream(tempFile)) {
                fos.write(bytes);
            }

            return parseId3WithJAudioTagger(tempFile, ext);
        } catch (Exception e) {
            return null;
        } finally {
            if (tempFile != null && tempFile.exists()) {

                tempFile.delete();
            }
        }
    }

    @Nullable
    private DsdMeta parseId3WithJAudioTagger(@NonNull File file, @NonNull String ext) {
        try {
            AudioFile audioFile = AudioFileIO.read(file);
            Tag tag = audioFile.getTag();

            if (tag == null)
                return null;

            String title = tag.getFirst(FieldKey.TITLE);
            String artist = tag.getFirst(FieldKey.ARTIST);
            String albumArtist = tag.getFirst(FieldKey.ALBUM_ARTIST);
            String album = tag.getFirst(FieldKey.ALBUM);
            String genre = tag.getFirst(FieldKey.GENRE);
            String year = tag.getFirst(FieldKey.YEAR);

            byte[] artworkBytes = null;
            Artwork artwork = tag.getFirstArtwork();

            if (artwork != null) {
                artworkBytes = artwork.getBinaryData();
            }

            return new DsdMeta(
                    title,
                    artist,
                    albumArtist,
                    album,
                    artworkBytes,
                    genre,
                    year,
                    0,
                    0L);
        } catch (Exception e) {
            Log.w(TAG, "JaudioTagger falhou: " + e.getMessage());
            return null;
        }
    }

    @Nullable
    private DsdMeta readId3At(
            @NonNull FileChannel channel,
            long offset,
            @NonNull Uri uri,
            @NonNull String fallbackName) throws IOException {
        if (offset < 0)
            return null;

        byte[] header = readAt(channel, offset, 10);
        if (header == null || !startsWith(header, "ID3"))
            return null;

        int totalSize = id3TotalSize(header, 0);
        if (totalSize <= 10)
            return null;

        return readId3Block(channel, offset, totalSize, uri, fallbackName);
    }

    @Nullable
    private DsdMeta readId3Block(
            @NonNull FileChannel channel,
            long offset,
            long size,
            @NonNull Uri uri,
            @NonNull String fallbackName) throws IOException {
        if (size <= 0)
            return null;

        int readSize = (int) Math.min(size, MAX_TAG_BYTES);
        byte[] bytes = readAt(channel, offset, readSize);

        if (bytes == null || bytes.length < 10)
            return null;

        return parseId3Bytes(bytes, uri, fallbackName);
    }

    @Nullable
    private DsdMeta findId3InTail(
            @NonNull FileChannel channel,
            long fileSize,
            @NonNull Uri uri,
            @NonNull String fallbackName) throws IOException {
        if (fileSize <= 0)
            return null;

        int tailSize = (int) Math.min(fileSize, MAX_TAG_BYTES);
        long tailStart = fileSize - tailSize;

        byte[] bytes = readAt(channel, tailStart, tailSize);
        if (bytes == null)
            return null;

        return findId3InBytes(bytes, uri, fallbackName);
    }

    @Nullable
    private DsdMeta findId3InBytes(
            @NonNull byte[] bytes,
            @NonNull Uri uri,
            @NonNull String fallbackName) {
        int offset = 0;

        while (offset <= bytes.length - 10) {
            if (bytes[offset] == 'I' &&
                    bytes[offset + 1] == 'D' &&
                    bytes[offset + 2] == '3') {

                int totalSize = id3TotalSize(bytes, offset);

                if (totalSize > 10 && offset + totalSize <= bytes.length) {
                    byte[] tag = Arrays.copyOfRange(bytes, offset, offset + totalSize);

                    DsdMeta meta = parseId3Bytes(tag, uri, fallbackName);
                    if (meta != null && meta.hasUsefulTextOrArtwork()) {
                        return meta;
                    }
                }
            }

            offset++;
        }

        return null;
    }

    @Nullable
    private DsdMeta parseId3WithMmr(
            @NonNull byte[] tagBytes,
            @NonNull Uri sourceUri,
            @NonNull String fallbackName) {
        if (tagBytes.length < 10 || !startsWith(tagBytes, "ID3"))
            return null;

        File tempFile = null;

        try {
            tempFile = File.createTempFile("dsd_mmr_", ".mp3", context.getCacheDir());

            try (FileOutputStream fos = new FileOutputStream(tempFile)) {
                fos.write(tagBytes);
            }

            MediaMetadataRetriever mmr = new MediaMetadataRetriever();

            try {
                mmr.setDataSource(tempFile.getAbsolutePath());

                String title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
                String artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
                String album = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM);
                String date = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE);
                String genre = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE);
                byte[] artwork = mmr.getEmbeddedPicture();

                return new DsdMeta(
                        title,
                        artist,
                        null,
                        album,
                        artwork,
                        genre,
                        date,
                        0,
                        0L);
            } finally {
                try {
                    mmr.release();
                } catch (Exception ignored) {
                }
            }
        } catch (Exception e) {
            return null;
        } finally {
            if (tempFile != null && tempFile.exists()) {

                tempFile.delete();
            }
        }
    }

    @Nullable
    private DsdMeta parseId3Manually(@NonNull byte[] tagBytes) {
        if (tagBytes.length < 10 || !startsWith(tagBytes, "ID3"))
            return null;

        int majorVersion = tagBytes[3] & 0xFF;
        int flags = tagBytes[5] & 0xFF;
        int tagSize = syncSafeToInt(tagBytes, 6);

        if (tagSize <= 0)
            return null;

        int tagEnd = Math.min(tagBytes.length, 10 + tagSize);
        int pos = 10;

        boolean hasExtendedHeader = (flags & 0x40) != 0;

        if (hasExtendedHeader && pos + 4 <= tagEnd) {
            int extSize;

            if (majorVersion == 4) {
                extSize = syncSafeToInt(tagBytes, pos);
            } else {
                extSize = readInt32Be(tagBytes, pos);
            }

            if (extSize > 0 && pos + extSize <= tagEnd) {
                pos += extSize;
            }
        }

        String title = null;
        String artist = null;
        String albumArtist = null;
        String album = null;
        String genre = null;
        String releaseDate = null;
        byte[] artwork = null;

        while (pos + 10 <= tagEnd) {
            String frameId = toAscii(tagBytes, pos, 4);

            if (frameId.trim().isEmpty())
                break;

            int frameSize;

            if (majorVersion == 4) {
                frameSize = syncSafeToInt(tagBytes, pos + 4);
            } else {
                frameSize = readInt32Be(tagBytes, pos + 4);
            }

            if (frameSize <= 0)
                break;

            int dataStart = pos + 10;
            int dataEnd = dataStart + frameSize;

            if (dataEnd > tagEnd || dataEnd > tagBytes.length)
                break;

            byte[] frameData = Arrays.copyOfRange(tagBytes, dataStart, dataEnd);

            if ("TIT2".equals(frameId)) {
                title = decodeTextFrame(frameData);
            } else if ("TPE1".equals(frameId)) {
                artist = decodeTextFrame(frameData);
            } else if ("TPE2".equals(frameId)) {
                albumArtist = decodeTextFrame(frameData);
            } else if ("TALB".equals(frameId)) {
                album = decodeTextFrame(frameData);
            } else if ("TCON".equals(frameId)) {
                genre = decodeTextFrame(frameData);
            } else if ("TDRC".equals(frameId) || "TYER".equals(frameId)) {
                releaseDate = decodeTextFrame(frameData);
            } else if ("APIC".equals(frameId)) {
                byte[] apic = decodeApicFrame(frameData);
                if (apic != null && apic.length > 0) {
                    artwork = apic;
                }
            }

            pos = dataEnd;
        }

        DsdMeta meta = new DsdMeta(
                title,
                artist,
                albumArtist,
                album,
                artwork,
                genre,
                releaseDate,
                0,
                0L);

        return meta.hasUsefulTextOrArtwork() ? meta : null;
    }

    @Nullable
    private static String decodeTextFrame(@NonNull byte[] data) {
        if (data.length < 2)
            return null;

        int encoding = data[0] & 0xFF;
        Charset charset = charsetForEncoding(encoding);

        int offset = 1;
        int length = data.length - 1;

        if (length <= 0)
            return null;

        String value = new String(data, offset, length, charset);

        value = value
                .replace("\u0000", "")
                .trim();

        return emptyToNull(value);
    }

    @Nullable
    private static byte[] decodeApicFrame(@NonNull byte[] data) {
        if (data.length < 5)
            return null;

        int encoding = data[0] & 0xFF;
        Charset textCharset = charsetForEncoding(encoding);

        int pos = 1;

        while (pos < data.length && data[pos] != 0) {
            pos++;
        }

        if (pos >= data.length)
            return null;


        pos++;

        if (pos >= data.length)
            return null;


        pos++;

        if (pos >= data.length)
            return null;


        if (encoding == 0 || encoding == 3) {
            while (pos < data.length && data[pos] != 0) {
                pos++;
            }
            pos++;
        } else {
            while (pos + 1 < data.length) {
                if (data[pos] == 0 && data[pos + 1] == 0) {
                    pos += 2;
                    break;
                }
                pos += 2;
            }
        }

        if (pos >= data.length)
            return null;

        return Arrays.copyOfRange(data, pos, data.length);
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

    private static int id3TotalSize(@NonNull byte[] bytes, int offset) {
        if (offset + 10 > bytes.length)
            return 0;

        if (bytes[offset] != 'I' || bytes[offset + 1] != 'D' || bytes[offset + 2] != '3') {
            return 0;
        }

        int bodySize = ((bytes[offset + 6] & 0x7F) << 21) |
                ((bytes[offset + 7] & 0x7F) << 14) |
                ((bytes[offset + 8] & 0x7F) << 7) |
                (bytes[offset + 9] & 0x7F);

        int footer = ((bytes[offset + 5] & 0x10) != 0) ? 10 : 0;

        return 10 + bodySize + footer;
    }

    @Nullable
    private static byte[] readAt(@NonNull FileChannel channel, long position, int size) throws IOException {
        if (size <= 0)
            return new byte[0];

        ByteBuffer buffer = ByteBuffer.allocate(size);
        channel.position(position);

        while (buffer.hasRemaining()) {
            int read = channel.read(buffer);
            if (read < 0)
                break;
        }

        return buffer.position() == size ? buffer.array() : null;
    }

    private static boolean startsWith(@NonNull byte[] data, @NonNull String ascii) {
        return startsWith(data, 0, ascii);
    }

    private static boolean startsWith(@NonNull byte[] data, int offset, @NonNull String ascii) {
        if (data.length < offset + ascii.length())
            return false;

        for (int i = 0; i < ascii.length(); i++) {
            if (data[offset + i] != (byte) ascii.charAt(i))
                return false;
        }

        return true;
    }

    private static String toAscii(@NonNull byte[] data, int offset, int length) {
        return new String(data, offset, length, StandardCharsets.US_ASCII);
    }

    private static int readUInt16Be(@NonNull byte[] b, int o) {
        return ((b[o] & 0xFF) << 8) |
                (b[o + 1] & 0xFF);
    }

    private static int readInt32Le(@NonNull byte[] b, int o) {
        return (b[o] & 0xFF) |
                ((b[o + 1] & 0xFF) << 8) |
                ((b[o + 2] & 0xFF) << 16) |
                ((b[o + 3] & 0xFF) << 24);
    }

    private static int readInt32Be(@NonNull byte[] b, int o) {
        return ((b[o] & 0xFF) << 24) |
                ((b[o + 1] & 0xFF) << 16) |
                ((b[o + 2] & 0xFF) << 8) |
                (b[o + 3] & 0xFF);
    }

    private static long readUInt64Le(@NonNull byte[] b, int o) {
        long value = 0;

        for (int i = 0; i < 8; i++) {
            value |= ((long) (b[o + i] & 0xFF)) << (8 * i);
        }

        return value;
    }

    private static long readUInt64Be(@NonNull byte[] b, int o) {
        long value = 0;

        for (int i = 0; i < 8; i++) {
            value = (value << 8) | (b[o + i] & 0xFFL);
        }

        return value;
    }

    private static int syncSafeToInt(@NonNull byte[] b, int o) {
        if (o + 4 > b.length)
            return 0;

        return ((b[o] & 0x7F) << 21) |
                ((b[o + 1] & 0x7F) << 14) |
                ((b[o + 2] & 0x7F) << 7) |
                (b[o + 3] & 0x7F);
    }

    private static String sha1(@NonNull String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1")
                    .digest(input.getBytes(StandardCharsets.UTF_8));

            StringBuilder hex = new StringBuilder(40);

            for (byte b : digest) {
                hex.append(String.format(Locale.US, "%02x", b));
            }

            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            return String.valueOf(input.hashCode());
        }
    }

    @Nullable
    private static String emptyToNull(@Nullable String value) {
        return value == null || value.trim().isEmpty() ? null : value.trim();
    }

    private static String stripExtension(@NonNull String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }

    private static String getExtension(@NonNull String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot >= 0
                ? fileName.substring(dot + 1).toLowerCase(Locale.ROOT)
                : "";
    }
}