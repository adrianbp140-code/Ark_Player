package androidx.media3.decoder.ffmpeg;

import androidx.annotation.Nullable;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.decoder.DecoderInputBuffer;
import androidx.media3.decoder.SimpleDecoder;
import androidx.media3.decoder.SimpleDecoderOutputBuffer;

import java.nio.ByteBuffer;

/**
 * FfmpegAudioDecoder: wrapper Java do decoder FFmpeg/JNI do Ark Player.
 *
 * Responsabilidades:
 * - mapear MIME type para codec FFmpeg/JNI;
 * - inicializar contexto nativo;
 * - expor sampleRate/channelCount reais para o Renderer;
 * - decodificar pacotes para PCM float;
 * - tratar DSD nativo via JNI;
 * - aplicar escudo de sample rate para o mixer Android no modo normal.
 */
public final class FfmpegAudioDecoder
        extends SimpleDecoder<DecoderInputBuffer, SimpleDecoderOutputBuffer, FfmpegDecoderException> {

    private static final int DEFAULT_INPUT_BUFFER_SIZE = 16 * 1024;
    private static final int MIN_OUTPUT_BUFFER_SIZE = 256 * 1024;
    private static final int MAX_EXPANSION_FACTOR = 32;

    /**
     * O bit usado historicamente no ExoPlayer/Media3 para decode-only.
     * Mantido literal para compatibilidade com o código existente.
     */
    private static final int BUFFER_FLAG_DECODE_ONLY = 0x80000000;

    private final long nativeContext;

    public final int sampleRate;
    public final int channelCount;

    /**
     * Quando true, deixa o JNI preservar a saída do decoder sem escudo 192kHz/2ch.
     * No fluxo atual do app, normalmente fica false.
     */
    public static volatile boolean bypassDownsample = false;

    public FfmpegAudioDecoder(
            Format format,
            int numInputBuffers,
            int numOutputBuffers,
            int initialInputBufferSize) throws FfmpegDecoderException {
        super(
                new DecoderInputBuffer[numInputBuffers],
                new SimpleDecoderOutputBuffer[numOutputBuffers]);

        int safeInitialInputBufferSize = initialInputBufferSize > 0 ? initialInputBufferSize
                : DEFAULT_INPUT_BUFFER_SIZE;

        setInitialInputBufferSize(safeInitialInputBufferSize);

        if (!FfmpegLibrary.isAvailable()) {
            throw new FfmpegDecoderException("FfmpegLibrary not available");
        }

        String codecName = getCodecName(format.sampleMimeType);

        if (codecName == null || codecName.isEmpty()) {
            throw new FfmpegDecoderException(
                    "Unsupported MIME type: " + format.sampleMimeType);
        }

        byte[] extraData = buildExtraData(format);

        int initTargetRate = format.sampleRate != Format.NO_VALUE && format.sampleRate > 0
                ? format.sampleRate
                : 48000;

        int initTargetChannels = format.channelCount != Format.NO_VALUE && format.channelCount > 0
                ? format.channelCount
                : 2;

        long tempContext = ffmpegInitialize(
                codecName,
                extraData,
                true,
                initTargetRate,
                initTargetChannels);

        /*
         * Fallback: alguns streams TrueHD/Atmos podem abrir como "mlp"
         * dependendo do build FFmpeg.
         */
        if (tempContext == 0 && "truehd".equals(codecName)) {
            codecName = "mlp";

            tempContext = ffmpegInitialize(
                    codecName,
                    extraData,
                    true,
                    initTargetRate,
                    initTargetChannels);
        }

        this.nativeContext = tempContext;

        if (this.nativeContext == 0) {
            throw new FfmpegDecoderException(
                    "Failed to initialize decoder for " + codecName);
        }

        int fileRate = ffmpegGetSampleRate(nativeContext);
        int fileChannels = ffmpegGetChannelCount(nativeContext);

        if (fileRate <= 0) {
            fileRate = initTargetRate;
        }

        if (fileChannels <= 0) {
            fileChannels = initTargetChannels;
        }

        /*
         * DSD: o JNI já devolve a taxa/canais finais processados.
         * Para DSD multicanal, seu FfmpegJni.cpp já faz o downmix nativo quando
         * necessário.
         */
        boolean isDsd = "audio/x-dsf".equals(format.sampleMimeType) ||
                "audio/dsd".equals(format.sampleMimeType) ||
                "audio/x-dff".equals(format.sampleMimeType);

        if (FfmpegAudioDecoder.bypassDownsample || isDsd) {
            this.sampleRate = fileRate;
            this.channelCount = fileChannels;
        } else {
            /*
             * Escudo do mixer Android:
             * - acima de 192kHz, reduz para 176.4kHz ou 192kHz;
             * - limita canais para stereo no modo normal.
             */
            if (fileRate > 192000) {
                this.sampleRate = (fileRate % 44100 == 0) ? 176400 : 192000;
            } else {
                this.sampleRate = fileRate;
            }

            this.channelCount = Math.min(fileChannels, 2);
        }
    }

    @Nullable
    @Override
    protected FfmpegDecoderException decode(
            DecoderInputBuffer inputBuffer,
            SimpleDecoderOutputBuffer outputBuffer,
            boolean reset) {
        if (reset) {
            ffmpegFlush(nativeContext);
        }

        ByteBuffer inputData = inputBuffer.data;

        if (inputData == null) {
            outputBuffer.addFlag(BUFFER_FLAG_DECODE_ONLY);
            return null;
        }

        int inputSize = inputData.limit();

        if (inputSize <= 0) {
            outputBuffer.addFlag(BUFFER_FLAG_DECODE_ONLY);
            return null;
        }

        int maxOutputSize = inputSize * MAX_EXPANSION_FACTOR;

        if (maxOutputSize < MIN_OUTPUT_BUFFER_SIZE) {
            maxOutputSize = MIN_OUTPUT_BUFFER_SIZE;
        }

        /*
         * Teto superior: 1 segundo de PCM float.
         * Evita OOM em pacote corrompido ou tamanho de input absurdo.
         */
        int maxOneSecondPcm = Math.max(1, this.sampleRate) *
                Math.max(1, this.channelCount) *
                4;

        if (maxOutputSize > maxOneSecondPcm) {
            maxOutputSize = maxOneSecondPcm;
        }

        ByteBuffer outputData = outputBuffer.init(inputBuffer.timeUs, maxOutputSize);

        int result = ffmpegDecode(
                nativeContext,
                inputData,
                inputSize,
                outputData);

        if (result < 0) {
            /*
             * EAGAIN (-11):
             * TrueHD/MLP pode precisar de mais packets antes de emitir PCM.
             * Não deve ser tratado como erro fatal.
             */
            if (result == -11) {
                outputBuffer.addFlag(BUFFER_FLAG_DECODE_ONLY);
                return null;
            }

            return new FfmpegDecoderException(
                    "Error decoding audio: " + result);
        }

        if (result > 0) {
            outputData.position(0);
            outputData.limit(result);
        } else {
            outputBuffer.addFlag(BUFFER_FLAG_DECODE_ONLY);
        }

        return null;
    }

    @Override
    public void release() {
        super.release();
        ffmpegRelease(nativeContext);
    }

    @Override
    public String getName() {
        return "ffmpeg" + FfmpegLibrary.ffmpegGetVersion();
    }

    @Override
    protected DecoderInputBuffer createInputBuffer() {
        return new DecoderInputBuffer(
                DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_DIRECT);
    }

    @Override
    protected SimpleDecoderOutputBuffer createOutputBuffer() {
        return new SimpleDecoderOutputBuffer(this::releaseOutputBuffer);
    }

    @Override
    protected FfmpegDecoderException createUnexpectedDecodeException(Throwable error) {
        return new FfmpegDecoderException("Unexpected decode error", error);
    }

    @Nullable
    private static byte[] buildExtraData(Format format) {
        if (format.initializationData.isEmpty()) {
            return null;
        }

        byte[] config = format.initializationData.get(0);

        if (config == null || config.length == 0) {
            return null;
        }

        /*
         * ALAC em MP4 costuma precisar do atom 'alac' encapsulado.
         */
        if (MimeTypes.AUDIO_ALAC.equals(format.sampleMimeType)) {
            byte[] extraData = new byte[config.length + 12];

            ByteBuffer buffer = ByteBuffer.wrap(extraData);
            buffer.putInt(extraData.length);
            buffer.putInt(0x616c6163); // 'alac'
            buffer.putInt(0); // version/reserved
            buffer.put(config);

            return extraData;
        }

        return config;
    }

    private static String getCodecName(@Nullable String mimeType) {
        if (mimeType == null) {
            return "";
        }

        switch (mimeType) {
            case MimeTypes.AUDIO_FLAC:
                return "flac";

            case MimeTypes.AUDIO_ALAC:
                return "alac";

            case MimeTypes.AUDIO_OPUS:
                return "libopus";

            case MimeTypes.AUDIO_VORBIS:
                return "vorbis";

            case MimeTypes.AUDIO_WAV:
                return "pcm_s16le";

            case MimeTypes.AUDIO_AAC:
                return "aac";

            case MimeTypes.AUDIO_MPEG:
                return "mp3";

            case MimeTypes.AUDIO_AC3:
                return "ac3";

            case MimeTypes.AUDIO_E_AC3:
            case MimeTypes.AUDIO_E_AC3_JOC:
                return "eac3";

            case "audio/x-dsf":
            case "audio/dsd":
                return "dsd_lsb";

            case "audio/x-dff":
                return "dsd_msb";

            case "audio/x-wavpack":
                return "wavpack";

            case "audio/x-aiff":
                return "pcm_s16be";

            case "audio/x-aiff-24":
                return "pcm_s24be";

            case "audio/x-aiff-32":
                return "pcm_s32be";

            case "audio/x-aiff-sowt":
                return "pcm_s16le";

            case "audio/x-aiff-sowt-24":
                return "pcm_s24le";

            case "audio/x-aiff-sowt-32":
                return "pcm_s32le";

            case "audio/x-aiff-fl32":
                return "pcm_f32be";

            case "audio/true-hd":
                return "truehd";

            case "audio/mlp":
            case "audio/vnd.dolby.mlp":
                return "mlp";

            default:
                return "";
        }
    }

    private native long ffmpegInitialize(
            String name,
            @Nullable byte[] extraData,
            boolean outputFloat,
            int sampleRate,
            int channelCount);

    private native int ffmpegDecode(
            long context,
            ByteBuffer inputData,
            int inputSize,
            ByteBuffer outputData);

    private native void ffmpegRelease(long context);

    private native void ffmpegFlush(long context);

    private native int ffmpegGetSampleRate(long context);

    private native int ffmpegGetChannelCount(long context);
}