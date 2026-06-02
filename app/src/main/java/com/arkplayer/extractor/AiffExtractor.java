package com.arkplayer.extractor;

import static java.lang.Math.max;
import static java.lang.Math.min;

import androidx.annotation.NonNull;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.ParserException;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.extractor.Extractor;
import androidx.media3.extractor.ExtractorInput;
import androidx.media3.extractor.ExtractorOutput;
import androidx.media3.extractor.PositionHolder;
import androidx.media3.extractor.SeekMap;
import androidx.media3.extractor.SeekPoint;
import androidx.media3.extractor.TrackOutput;

import java.io.IOException;



















@UnstableApi
public final class AiffExtractor implements Extractor {

    private static final int FOURCC_FORM = fourCc("FORM");
    private static final int FOURCC_AIFF = fourCc("AIFF");
    private static final int FOURCC_AIFC = fourCc("AIFC");
    private static final int FOURCC_COMM = fourCc("COMM");
    private static final int FOURCC_SSND = fourCc("SSND");

    private static final int FOURCC_NONE = fourCc("NONE");
    private static final int FOURCC_SOWT = fourCc("sowt");
    private static final int FOURCC_FL32 = fourCc("fl32");
    private static final int FOURCC_FL32U = fourCc("FL32");

    private static final int TARGET_SAMPLES_PER_SECOND = 10;

    private static final int STATE_READING_HEADER = 0;
    private static final int STATE_READING_SAMPLE_DATA = 1;

    private final byte[] scratch = new byte[32];

    private ExtractorOutput extractorOutput;
    private TrackOutput trackOutput;

    private int state = STATE_READING_HEADER;

    private int channels = Format.NO_VALUE;
    private int bitsPerSample = Format.NO_VALUE;
    private int sampleRate = Format.NO_VALUE;
    private int compressionType = FOURCC_NONE;

    private int bytesPerFrame = 0;
    private long sampleFrameCount = C.LENGTH_UNSET;

    private long dataStartPosition = C.POSITION_UNSET;
    private long dataEndPosition = C.POSITION_UNSET;

    private int targetSampleSizeBytes = 0;
    private int pendingOutputBytes = 0;

    private long outputFrameCount = 0L;
    private long startTimeUs = 0L;

    @Override
    public boolean sniff(@NonNull ExtractorInput input) throws IOException {
        if (!input.peekFully(scratch, 0, 12, true)) {
            return false;
        }

        int formType = readInt(scratch, 0);
        int aiffType = readInt(scratch, 8);

        input.resetPeekPosition();

        return formType == FOURCC_FORM &&
                (aiffType == FOURCC_AIFF || aiffType == FOURCC_AIFC);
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
            readHeader(input);
            state = STATE_READING_SAMPLE_DATA;
            return RESULT_CONTINUE;
        }

        return readSampleData(input);
    }

    @Override
    public void seek(long position, long timeUs) {
        if (position == 0) {
            state = STATE_READING_HEADER;
            outputFrameCount = 0L;
        } else {
            state = STATE_READING_SAMPLE_DATA;

            if (dataStartPosition != C.POSITION_UNSET &&
                    position >= dataStartPosition &&
                    bytesPerFrame > 0) {
                outputFrameCount = (position - dataStartPosition) / bytesPerFrame;
            } else {
                outputFrameCount = 0L;
            }
        }

        startTimeUs = timeUs;
        pendingOutputBytes = 0;
    }

    @Override
    public void release() {

    }

    private void readHeader(@NonNull ExtractorInput input) throws IOException {
        input.readFully(scratch, 0, 12);

        int formType = readInt(scratch, 0);
        long formSize = readUnsignedInt(scratch, 4);
        int aiffType = readInt(scratch, 8);

        if (formType != FOURCC_FORM) {
            throw ParserException.createForMalformedContainer(
                    "AIFF inválido: FORM ausente.",
                    null
            );
        }

        boolean isAifc = aiffType == FOURCC_AIFC;

        if (aiffType != FOURCC_AIFF && aiffType != FOURCC_AIFC) {
            throw ParserException.createForMalformedContainer(
                    "AIFF inválido: tipo não suportado.",
                    null
            );
        }

        long formEnd = formSize > 0 ? 8L + formSize : C.POSITION_UNSET;

        boolean foundComm = false;
        boolean foundSsnd = false;

        while (true) {
            long chunkStart = input.getPosition();

            if (formEnd != C.POSITION_UNSET && chunkStart + 8 > formEnd) {
                break;
            }

            if (!input.readFully(scratch, 0, 8, true)) {
                break;
            }

            int chunkId = readInt(scratch, 0);
            long chunkSize = readUnsignedInt(scratch, 4);
            long chunkDataStart = input.getPosition();

            if (chunkSize < 0) {
                throw ParserException.createForMalformedContainer(
                        "AIFF inválido: chunkSize negativo.",
                        null
                );
            }

            if (chunkId == FOURCC_COMM) {
                readCommChunk(input, chunkSize, isAifc);
                foundComm = true;

                long expectedNext = chunkDataStart + chunkSize + (chunkSize & 1L);
                long current = input.getPosition();

                if (expectedNext > current) {
                    skipFully(input, expectedNext - current);
                }
            } else if (chunkId == FOURCC_SSND) {
                if (chunkSize < 8) {
                    throw ParserException.createForMalformedContainer(
                            "AIFF SSND muito pequeno.",
                            null
                    );
                }

                input.readFully(scratch, 0, 8);

                long offset = readUnsignedInt(scratch, 0);
                readUnsignedInt(scratch, 4);

                dataStartPosition = chunkDataStart + 8L + offset;
                dataEndPosition = chunkDataStart + chunkSize;

                if (dataStartPosition > dataEndPosition) {
                    throw ParserException.createForMalformedContainer(
                            "AIFF inválido: offset SSND maior que dados.",
                            null
                    );
                }

                if (offset > 0) {
                    skipFully(input, offset);
                }

                foundSsnd = true;






                if (foundComm) {
                    break;
                }
            } else {
                skipFully(input, chunkSize);

                long expectedNext = chunkDataStart + chunkSize + (chunkSize & 1L);
                long current = input.getPosition();

                if (expectedNext > current) {
                    skipFully(input, expectedNext - current);
                }
            }

            if (foundComm && foundSsnd) {
                break;
            }
        }

        if (!foundComm) {
            throw ParserException.createForMalformedContainer(
                    "AIFF inválido: chunk COMM ausente.",
                    null
            );
        }

        if (!foundSsnd) {
            throw ParserException.createForMalformedContainer(
                    "AIFF inválido: chunk SSND ausente.",
                    null
            );
        }

        if (channels <= 0 || sampleRate <= 0 || bitsPerSample <= 0) {
            throw ParserException.createForMalformedContainer(
                    "AIFF inválido: COMM incompleto.",
                    null
            );
        }

        bytesPerFrame = channels * ((bitsPerSample + 7) / 8);

        if (bytesPerFrame <= 0) {
            throw ParserException.createForMalformedContainer(
                    "AIFF inválido: bytesPerFrame inválido.",
                    null
            );
        }

        targetSampleSizeBytes =
                max(
                        bytesPerFrame,
                        (sampleRate / TARGET_SAMPLES_PER_SECOND) * bytesPerFrame
                );

        targetSampleSizeBytes =
                (targetSampleSizeBytes / bytesPerFrame) * bytesPerFrame;

        if (targetSampleSizeBytes <= 0) {
            targetSampleSizeBytes = bytesPerFrame;
        }

        outputFormatAndSeekMap();

        long current = input.getPosition();

        if (current < dataStartPosition) {
            skipFully(input, dataStartPosition - current);
        }





        if (input.getPosition() > dataStartPosition) {
            throw ParserException.createForMalformedContainer(
                    "AIFF não suportado: cursor passou do início do áudio.",
                    null
            );
        }

        pendingOutputBytes = 0;
        outputFrameCount = 0L;
    }

    private void readCommChunk(
            @NonNull ExtractorInput input,
            long chunkSize,
            boolean isAifc) throws IOException {
        if (chunkSize < 18) {
            throw ParserException.createForMalformedContainer(
                    "AIFF COMM muito pequeno.",
                    null);
        }

        if (chunkSize > Integer.MAX_VALUE) {
            throw ParserException.createForMalformedContainer(
                    "AIFF COMM grande demais.",
                    null);
        }

        byte[] comm = new byte[(int) chunkSize];
        input.readFully(comm, 0, comm.length);

        channels = readUnsignedShort(comm, 0);
        sampleFrameCount = readUnsignedInt(comm, 2);
        bitsPerSample = readUnsignedShort(comm, 6);
        sampleRate = (int) Math.round(readIeeeExtended80(comm, 8));

        if (isAifc) {
            if (comm.length >= 22) {
                compressionType = readInt(comm, 18);
            } else {
                compressionType = FOURCC_NONE;
            }
        } else {
            compressionType = FOURCC_NONE;
        }

        if (compressionType == FOURCC_FL32 || compressionType == FOURCC_FL32U) {
            bitsPerSample = 32;
        }
    }

    private void readSsndChunk(
            @NonNull ExtractorInput input,
            long chunkSize,
            long chunkDataStart) throws IOException {
        if (chunkSize < 8) {
            throw ParserException.createForMalformedContainer(
                    "AIFF SSND muito pequeno.",
                    null);
        }

        input.readFully(scratch, 0, 8);

        long offset = readUnsignedInt(scratch, 0);
        long blockSize = readUnsignedInt(scratch, 4);

        long sampleDataStart = chunkDataStart + 8L + offset;
        long sampleDataEnd = chunkDataStart + chunkSize;

        if (sampleDataStart > sampleDataEnd) {
            throw ParserException.createForMalformedContainer(
                    "AIFF SSND inválido: offset maior que dados.",
                    null);
        }

        dataStartPosition = sampleDataStart;
        dataEndPosition = sampleDataEnd;

        if (offset > 0) {
            skipFully(input, offset);
        }
    }

    private void outputFormatAndSeekMap() {
        int constantBitrate = sampleRate * bytesPerFrame * 8;
        String mimeType = resolveMimeType(compressionType, bitsPerSample);

        int maxInputSize = max(targetSampleSizeBytes, bytesPerFrame * 1024);

        Format format = new Format.Builder()
                .setSampleMimeType(mimeType)
                .setContainerMimeType("audio/x-aiff")
                .setSampleRate(sampleRate)
                .setChannelCount(channels)
                .setAverageBitrate(constantBitrate)
                .setPeakBitrate(constantBitrate)
                .setMaxInputSize(maxInputSize)
                .setPcmEncoding(resolvePcmEncoding(bitsPerSample))
                .build();

        trackOutput.format(format);

        long durationUs;
        long frames = (dataEndPosition - dataStartPosition) / bytesPerFrame;

        if (sampleFrameCount != C.LENGTH_UNSET && sampleFrameCount > 0) {
            frames = min(frames, sampleFrameCount);
        }

        durationUs = scaleFramesToUs(frames, sampleRate);

        extractorOutput.seekMap(
                new AiffSeekMap(
                        dataStartPosition,
                        dataEndPosition,
                        bytesPerFrame,
                        sampleRate,
                        durationUs));
    }

    private static int resolvePcmEncoding(int bits) {
        switch (bits) {
            case 8:
                return C.ENCODING_PCM_8BIT;
            case 16:
                return C.ENCODING_PCM_16BIT;
            case 24:
                return C.ENCODING_PCM_24BIT;
            case 32:
                return C.ENCODING_PCM_32BIT;
            default:
                return C.ENCODING_INVALID;
        }
    }

    private static String resolveMimeType(int compression, int bits) {
        if (compression == FOURCC_FL32 || compression == FOURCC_FL32U) {
            return "audio/x-aiff-fl32";
        }

        if (compression == FOURCC_SOWT) {
            if (bits == 24)
                return "audio/x-aiff-sowt-24";
            if (bits == 32)
                return "audio/x-aiff-sowt-32";
            return "audio/x-aiff-sowt";
        }

        if (bits == 24)
            return "audio/x-aiff-24";
        if (bits == 32)
            return "audio/x-aiff-32";

        return "audio/x-aiff";
    }

    private int readSampleData(@NonNull ExtractorInput input) throws IOException {
        if (dataStartPosition == C.POSITION_UNSET || dataEndPosition == C.POSITION_UNSET) {
            return RESULT_END_OF_INPUT;
        }

        long currentPosition = input.getPosition();

        if (currentPosition < dataStartPosition) {
            skipFully(input, dataStartPosition - currentPosition);
            currentPosition = input.getPosition();
        }

        long bytesLeft = dataEndPosition - currentPosition;

        if (bytesLeft <= 0) {
            int pendingFrames = pendingOutputBytes / bytesPerFrame;
            if (pendingFrames > 0) {
                int size = pendingFrames * bytesPerFrame;
                int offset = pendingOutputBytes - size;
                commitPendingSample(size, offset);
            }
            pendingOutputBytes = 0;
            return RESULT_END_OF_INPUT;
        }

        while (bytesLeft > 0 && pendingOutputBytes < targetSampleSizeBytes) {
            int bytesToRead = (int) min(targetSampleSizeBytes - pendingOutputBytes, bytesLeft);
            int bytesAppended = trackOutput.sampleData(input, bytesToRead, true);

            if (bytesAppended == C.RESULT_END_OF_INPUT) {
                break;
            }

            pendingOutputBytes += bytesAppended;
            bytesLeft -= bytesAppended;
        }

        int pendingFrames = pendingOutputBytes / bytesPerFrame;
        if (pendingFrames > 0) {
            int size = pendingFrames * bytesPerFrame;
            int offset = pendingOutputBytes - size;
            commitPendingSample(size, offset);
            pendingOutputBytes = offset;
        }

        return bytesLeft <= 0 && pendingOutputBytes == 0 ? RESULT_END_OF_INPUT : RESULT_CONTINUE;
    }

    private void commitPendingSample(int size, int offset) {
        long timeUs = startTimeUs + scaleFramesToUs(outputFrameCount, sampleRate);

        trackOutput.sampleMetadata(
                timeUs,
                C.BUFFER_FLAG_KEY_FRAME,
                size,
                offset,
                null);

        outputFrameCount += size / bytesPerFrame;
    }

    private static final class AiffSeekMap implements SeekMap {

        private final long dataStartPosition;
        private final long dataEndPosition;
        private final int bytesPerFrame;
        private final int sampleRate;
        private final long durationUs;

        AiffSeekMap(
                long dataStartPosition,
                long dataEndPosition,
                int bytesPerFrame,
                int sampleRate,
                long durationUs) {
            this.dataStartPosition = dataStartPosition;
            this.dataEndPosition = dataEndPosition;
            this.bytesPerFrame = max(1, bytesPerFrame);
            this.sampleRate = sampleRate;
            this.durationUs = durationUs;
        }

        @Override
        public boolean isSeekable() {
            return dataStartPosition != C.POSITION_UNSET &&
                    dataEndPosition != C.POSITION_UNSET &&
                    bytesPerFrame > 0 &&
                    sampleRate > 0 &&
                    durationUs != C.TIME_UNSET;
        }

        @Override
        public long getDurationUs() {
            return durationUs;
        }

        @Override
        public SeekPoints getSeekPoints(long timeUs) {
            if (!isSeekable()) {
                SeekPoint point = new SeekPoint(0L, dataStartPosition);
                return new SeekPoints(point);
            }

            long dataSize = max(0L, dataEndPosition - dataStartPosition);

            long requestedFrame = (timeUs * sampleRate) / C.MICROS_PER_SECOND;

            long requestedOffset = requestedFrame * bytesPerFrame;

            requestedOffset = constrainValue(requestedOffset, 0L, dataSize);

            requestedOffset = (requestedOffset / bytesPerFrame) * bytesPerFrame;

            long seekPosition = dataStartPosition + requestedOffset;

            long actualFrame = requestedOffset / bytesPerFrame;
            long actualTimeUs = scaleFramesToUs(actualFrame, sampleRate);

            SeekPoint first = new SeekPoint(actualTimeUs, seekPosition);

            if (actualTimeUs >= timeUs ||
                    seekPosition >= dataEndPosition - bytesPerFrame) {
                return new SeekPoints(first);
            }

            long secondOffset = constrainValue(
                    requestedOffset + bytesPerFrame,
                    0L,
                    dataSize);

            long secondPosition = dataStartPosition + secondOffset;
            long secondFrame = secondOffset / bytesPerFrame;
            long secondTimeUs = scaleFramesToUs(secondFrame, sampleRate);

            SeekPoint second = new SeekPoint(secondTimeUs, secondPosition);

            return new SeekPoints(first, second);
        }

        private static long constrainValue(long value, long min, long max) {
            return Math.max(min, Math.min(max, value));
        }
    }

    private static long scaleFramesToUs(long frames, int sampleRate) {
        if (sampleRate <= 0)
            return 0L;
        return (frames * C.MICROS_PER_SECOND) / sampleRate;
    }




    private static double readIeeeExtended80(byte[] data, int offset) {
        int exponent = ((data[offset] & 0x7F) << 8) |
                (data[offset + 1] & 0xFF);

        if (exponent == 0)
            return 0.0;

        boolean negative = (data[offset] & 0x80) != 0;

        long highMantissa = readUnsignedInt(data, offset + 2);
        long lowMantissa = readUnsignedInt(data, offset + 6);

        double mantissa = highMantissa * 4294967296.0 + lowMantissa;

        double value = Math.scalb(mantissa, exponent - 16383 - 63);

        return negative ? -value : value;
    }

    private static int readInt(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 24) |
                ((data[offset + 1] & 0xFF) << 16) |
                ((data[offset + 2] & 0xFF) << 8) |
                (data[offset + 3] & 0xFF);
    }

    private static int readUnsignedShort(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 8) |
                (data[offset + 1] & 0xFF);
    }

    private static long readUnsignedInt(byte[] data, int offset) {
        return ((long) readInt(data, offset)) & 0xFFFFFFFFL;
    }

    private static int fourCc(String value) {
        return (value.charAt(0) << 24) |
                (value.charAt(1) << 16) |
                (value.charAt(2) << 8) |
                value.charAt(3);
    }

    private static void skipFully(
            @NonNull ExtractorInput input,
            long bytesToSkip) throws IOException {
        while (bytesToSkip > 0) {
            int skipped = (int) min(bytesToSkip, Integer.MAX_VALUE);
            input.skipFully(skipped);
            bytesToSkip -= skipped;
        }
    }
}