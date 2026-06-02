package com.arkplayer.extractor;

import androidx.annotation.NonNull;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.ParserException;
import androidx.media3.common.util.ParsableByteArray;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.extractor.Extractor;
import androidx.media3.extractor.ExtractorInput;
import androidx.media3.extractor.ExtractorOutput;
import androidx.media3.extractor.PositionHolder;
import androidx.media3.extractor.SeekMap;
import androidx.media3.extractor.SeekPoint;
import androidx.media3.extractor.TrackOutput;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Collections;





@UnstableApi
public final class DsfExtractor implements Extractor {

    private static final int MAGIC_DSD = 0x44534420;
    private static final int MAGIC_FMT = 0x666d7420;
    private static final int MAGIC_DATA = 0x64617461;

    private static final int DSD_CHUNK_SIZE = 28;
    private static final int CHUNK_HEADER_SIZE = 12;


    private static final int BLOCK_CYCLE_COUNT = 16;

    private static final int STATE_READING_HEADER = 0;
    private static final int STATE_READING_SAMPLE_DATA = 1;

    private ExtractorOutput extractorOutput;
    private TrackOutput trackOutput;

    private int state = STATE_READING_HEADER;

    private long dataStartPos = C.POSITION_UNSET;
    private long dataEndPos = C.POSITION_UNSET;

    private int sampleRate = Format.NO_VALUE;
    private int channelCount = Format.NO_VALUE;
    private int bitsPerSample = 1;
    private int blockSize = 4096;

    private int cycleSize = 0;
    private int targetSampleSize = 0;
    private int bytesPerSecond = 0;

    private long totalDurationUs = C.TIME_UNSET;
    private long bytesReadTotal = 0L;
    private byte[] sampleBuffer = new byte[0];
    private final ParsableByteArray sampleScratch = new ParsableByteArray();

    @Override
    public boolean sniff(@NonNull ExtractorInput input) throws IOException {
        byte[] header = new byte[4];
        if (!input.peekFully(header, 0, 4, true)) {
            return false;
        }
        input.resetPeekPosition();
        return readInt32Be(header, 0) == MAGIC_DSD;
    }

    @Override
    public void init(@NonNull ExtractorOutput output) {
        extractorOutput = output;
        trackOutput = output.track(0, C.TRACK_TYPE_AUDIO);
        output.endTracks();
    }

    @Override
    public int read(
            @NonNull ExtractorInput input,
            @NonNull PositionHolder seekPosition) throws IOException {
        if (state == STATE_READING_HEADER) {
            readHeaders(input);
            state = STATE_READING_SAMPLE_DATA;
            return RESULT_CONTINUE;
        }
        return readSampleData(input);
    }

    @Override
    public void seek(long position, long timeUs) {
        if (position == 0) {
            state = STATE_READING_HEADER;
            bytesReadTotal = 0L;
        } else {
            state = STATE_READING_SAMPLE_DATA;
            if (dataStartPos != C.POSITION_UNSET && position >= dataStartPos) {
                bytesReadTotal = position - dataStartPos;
            } else {
                bytesReadTotal = 0L;
            }
        }
    }

    @Override
    public void release() { }

    private void readHeaders(@NonNull ExtractorInput input) throws IOException {
        byte[] dsdHeader = new byte[DSD_CHUNK_SIZE];
        input.readFully(dsdHeader, 0, DSD_CHUNK_SIZE);

        if (readInt32Be(dsdHeader, 0) != MAGIC_DSD) {
            throw ParserException.createForMalformedContainer("Arquivo DSF inválido.", null);
        }

        long declaredFileSize = readUInt64Le(dsdHeader, 12);
        boolean foundFmt = false;
        boolean foundData = false;

        while (!foundData) {
            long chunkStart = input.getPosition();
            byte[] chunkHeader = new byte[CHUNK_HEADER_SIZE];

            if (!input.readFully(chunkHeader, 0, CHUNK_HEADER_SIZE, true)) {
                break;
            }

            int chunkId = readInt32Be(chunkHeader, 0);
            long chunkSize = readUInt64Le(chunkHeader, 4);

            if (chunkSize < CHUNK_HEADER_SIZE) {
                throw ParserException.createForMalformedContainer("DSF chunk inválido.", null);
            }

            long payloadSize = chunkSize - CHUNK_HEADER_SIZE;
            long payloadStart = input.getPosition();

            if (chunkId == MAGIC_FMT) {
                readFmtChunk(input, payloadSize);
                foundFmt = true;
            } else if (chunkId == MAGIC_DATA) {
                dataStartPos = payloadStart;
                dataEndPos = chunkStart + chunkSize;

                if (declaredFileSize > 0) {
                    dataEndPos = Math.min(dataEndPos, declaredFileSize);
                }
                foundData = true;
            } else {
                skipFully(input, payloadSize);
            }

            if (!foundData) {
                long expectedNext = chunkStart + chunkSize;
                long current = input.getPosition();
                if (expectedNext > current) {
                    skipFully(input, expectedNext - current);
                }
            }
        }

        if (!foundFmt || !foundData || dataStartPos == C.POSITION_UNSET || sampleRate <= 0 || channelCount <= 0) {
            throw ParserException.createForMalformedContainer("DSF incompleto ou inválido.", null);
        }

        if (blockSize <= 0) {
            blockSize = 4096;
        }

        cycleSize = blockSize * channelCount;
        targetSampleSize = cycleSize * BLOCK_CYCLE_COUNT;


        if (bitsPerSample == 1) {

            this.bytesPerSecond = (sampleRate * channelCount) / 8;
        } else {

            this.bytesPerSecond = (int) (((long) sampleRate * channelCount * bitsPerSample) / 8);
        }

        long dataSize = Math.max(0L, dataEndPos - dataStartPos);

        if (bytesPerSecond > 0 && dataSize > 0) {
            totalDurationUs = androidx.media3.common.util.Util.scaleLargeTimestamp(
                    dataSize,
                    C.MICROS_PER_SECOND,
                    bytesPerSecond
            );
        } else {
            totalDurationUs = C.TIME_UNSET;
        }

        outputFormatAndSeekMap();

        long current = input.getPosition();
        if (current < dataStartPos) {
            skipFully(input, dataStartPos - current);
        }

        bytesReadTotal = Math.max(0L, input.getPosition() - dataStartPos);
    }

    private void readFmtChunk(@NonNull ExtractorInput input, long payloadSize) throws IOException {
        int readSize = (int) Math.min(payloadSize, 64);
        byte[] fmt = new byte[readSize];
        input.readFully(fmt, 0, readSize);

        channelCount = readInt32Le(fmt, 12);
        sampleRate = readInt32Le(fmt, 16);
        bitsPerSample = readInt32Le(fmt, 20);
        long sampleCount = readUInt64Le(fmt, 24);
        blockSize = readInt32Le(fmt, 32);

        if (bitsPerSample <= 0) bitsPerSample = 1;
        if (blockSize <= 0) blockSize = 4096;
        if (payloadSize > readSize) skipFully(input, payloadSize - readSize);

        if (sampleRate > 0 && sampleCount > 0) {
            totalDurationUs = androidx.media3.common.util.Util.scaleLargeTimestamp(
                    sampleCount,
                    C.MICROS_PER_SECOND,
                    sampleRate
            );
        }
    }

    private void outputFormatAndSeekMap() {
        byte[] blockSizeInitData = ByteBuffer.allocate(4)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putInt(blockSize)
                .array();

        Format format = new Format.Builder()
                .setSampleMimeType("audio/x-dsf")
                .setContainerMimeType("audio/x-dsf")
                .setSampleRate(sampleRate)
                .setChannelCount(channelCount)
                .setMaxInputSize(Math.max(targetSampleSize, cycleSize))
                .setInitializationData(Collections.singletonList(blockSizeInitData))
                .build();

        trackOutput.format(format);
        extractorOutput.seekMap(new DsfSeekMap(dataStartPos, dataEndPos, bytesPerSecond, cycleSize, totalDurationUs));
    }

    private int readSampleData(@NonNull ExtractorInput input) throws IOException {
        long currentPosition = input.getPosition();

        if (currentPosition < dataStartPos) {
            skipFully(input, dataStartPos - currentPosition);
            currentPosition = input.getPosition();
        }

        if (currentPosition >= dataEndPos) {
            return RESULT_END_OF_INPUT;
        }

        long bytesRemaining = dataEndPos - currentPosition;
        if (bytesRemaining <= 0) {
            return RESULT_END_OF_INPUT;
        }

        int bytesToRead = (int) Math.min(targetSampleSize, bytesRemaining);


        if (cycleSize > 0) {
            bytesToRead = (bytesToRead / cycleSize) * cycleSize;
        }

        if (bytesToRead <= 0) {
            skipFully(input, bytesRemaining);
            return RESULT_END_OF_INPUT;
        }

        ensureSampleBuffer(bytesToRead);

        if (!input.readFully(sampleBuffer, 0, bytesToRead, true)) {
            return RESULT_END_OF_INPUT;
        }

        sampleScratch.reset(sampleBuffer, bytesToRead);
        trackOutput.sampleData(sampleScratch, bytesToRead);

        long timeUs = getTimeUsForBytes(bytesReadTotal);
        bytesReadTotal += bytesToRead;

        trackOutput.sampleMetadata(timeUs, C.BUFFER_FLAG_KEY_FRAME, bytesToRead, 0, null);
        return RESULT_CONTINUE;
    }

    private void ensureSampleBuffer(int requiredSize) {
        if (sampleBuffer.length < requiredSize) {
            sampleBuffer = new byte[requiredSize];
        }
    }

    private long getTimeUsForBytes(long bytesFromDataStart) {
        if (bytesPerSecond <= 0) return 0L;
        return androidx.media3.common.util.Util.scaleLargeTimestamp(
                bytesFromDataStart,
                C.MICROS_PER_SECOND,
                bytesPerSecond
        );
    }

    private static final class DsfSeekMap implements SeekMap {
        private final long dataStartPos;
        private final long dataEndPos;
        private final int bytesPerSecond;
        private final int cycleSize;
        private final long durationUs;

        DsfSeekMap(long dataStartPos, long dataEndPos, int bytesPerSecond, int cycleSize, long durationUs) {
            this.dataStartPos = dataStartPos;
            this.dataEndPos = dataEndPos;
            this.bytesPerSecond = bytesPerSecond;
            this.cycleSize = Math.max(1, cycleSize);
            this.durationUs = durationUs;
        }

        @Override public boolean isSeekable() {
            return dataStartPos != C.POSITION_UNSET && dataEndPos != C.POSITION_UNSET && bytesPerSecond > 0 && durationUs != C.TIME_UNSET;
        }
        @Override public long getDurationUs() { return durationUs; }

        @Override
        public SeekPoints getSeekPoints(long timeUs) {
            if (!isSeekable()) return new SeekPoints(new SeekPoint(0L, dataStartPos));

            long dataSize = Math.max(0L, dataEndPos - dataStartPos);
            long requestedOffset = androidx.media3.common.util.Util.scaleLargeTimestamp(
                    timeUs,
                    bytesPerSecond,
                    C.MICROS_PER_SECOND
            );
            requestedOffset = constrainValue(requestedOffset, 0L, dataSize);
            requestedOffset = (requestedOffset / cycleSize) * cycleSize;

            long position = dataStartPos + requestedOffset;
            long actualTimeUs = androidx.media3.common.util.Util.scaleLargeTimestamp(
                    requestedOffset,
                    C.MICROS_PER_SECOND,
                    bytesPerSecond
            );

            SeekPoint first = new SeekPoint(actualTimeUs, position);

            if (actualTimeUs >= timeUs || position >= dataEndPos - cycleSize) {
                return new SeekPoints(first);
            }

            long secondOffset = constrainValue(requestedOffset + cycleSize, 0L, dataSize);
            long secondPosition = dataStartPos + secondOffset;
            long secondTimeUs = androidx.media3.common.util.Util.scaleLargeTimestamp(
                    secondOffset,
                    C.MICROS_PER_SECOND,
                    bytesPerSecond
            );

            return new SeekPoints(first, new SeekPoint(secondTimeUs, secondPosition));
        }

        private static long constrainValue(long value, long min, long max) {
            return Math.max(min, Math.min(max, value));
        }
    }

    private static void skipFully(@NonNull ExtractorInput input, long bytesToSkip) throws IOException {
        while (bytesToSkip > 0) {
            int skipped = (int) Math.min(bytesToSkip, Integer.MAX_VALUE);
            input.skipFully(skipped);
            bytesToSkip -= skipped;
        }
    }

    private static int readInt32Be(@NonNull byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 24) | ((data[offset + 1] & 0xFF) << 16) | ((data[offset + 2] & 0xFF) << 8) | (data[offset + 3] & 0xFF);
    }

    private static int readInt32Le(@NonNull byte[] data, int offset) {
        return (data[offset] & 0xFF) | ((data[offset + 1] & 0xFF) << 8) | ((data[offset + 2] & 0xFF) << 16) | ((data[offset + 3] & 0xFF) << 24);
    }

    private static long readUInt64Le(@NonNull byte[] data, int offset) {
        long value = 0L;
        for (int i = 0; i < 8; i++) {
            value |= ((long) data[offset + i] & 0xFFL) << (8 * i);
        }
        return value;
    }
}
