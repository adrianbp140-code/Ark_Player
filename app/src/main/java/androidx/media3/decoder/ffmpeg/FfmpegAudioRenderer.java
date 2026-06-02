package androidx.media3.decoder.ffmpeg;

import android.os.Handler;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.TraceUtil;
import androidx.media3.decoder.Decoder;
import androidx.media3.exoplayer.RendererCapabilities;
import androidx.media3.exoplayer.audio.AudioRendererEventListener;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DecoderAudioRenderer;

/**
 * FfmpegAudioRenderer: porteiro do motor Ark Player.
 * Autoriza formatos suportados pelo FFmpeg/JNI e repassa o formato PCM final ao AudioSink.
 */
public final class FfmpegAudioRenderer extends DecoderAudioRenderer {

    public FfmpegAudioRenderer() {
        this(null, null);
    }

    public FfmpegAudioRenderer(
            @Nullable Handler eventHandler,
            @Nullable AudioRendererEventListener eventListener
    ) {
        super(eventHandler, eventListener);
    }

    public FfmpegAudioRenderer(
            @Nullable Handler eventHandler,
            @Nullable AudioRendererEventListener eventListener,
            AudioSink audioSink
    ) {
        super(eventHandler, eventListener, audioSink);
    }

    @Override
    public String getName() {
        return "FfmpegAudioRenderer";
    }

    @Override
    protected int supportsFormatInternal(Format format) {
        if (!FfmpegLibrary.isAvailable()) {
            return RendererCapabilities.create(C.FORMAT_UNSUPPORTED_TYPE);
        }

        String codecName = getCodecNameForRenderer(format.sampleMimeType);

        if (codecName == null || codecName.isEmpty()) {
            return RendererCapabilities.create(C.FORMAT_UNSUPPORTED_SUBTYPE);
        }

        // DSD é tratado pelo nosso JNI, não depende de avcodec_find_decoder().
        if (codecName.startsWith("dsd_")) {
            return RendererCapabilities.create(C.FORMAT_HANDLED);
        }

        return FfmpegLibrary.ffmpegHasDecoder(codecName)
                ? RendererCapabilities.create(C.FORMAT_HANDLED)
                : RendererCapabilities.create(C.FORMAT_UNSUPPORTED_SUBTYPE);
    }

    private static String getCodecNameForRenderer(@Nullable String mimeType) {
        if (mimeType == null) return "";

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

    @Override
    protected FfmpegAudioDecoder createDecoder(
            Format format,
            @Nullable androidx.media3.decoder.CryptoConfig cryptoConfig
    ) throws FfmpegDecoderException {
        TraceUtil.beginSection("createFfmpegAudioDecoder");

        int initialInputBufferSize =
                format.maxInputSize != Format.NO_VALUE ? format.maxInputSize : 16384;

        FfmpegAudioDecoder decoder =
                new FfmpegAudioDecoder(format, 16, 16, initialInputBufferSize);

        TraceUtil.endSection();
        return decoder;
    }

    @Override
    protected Format getOutputFormat(Decoder decoder) {
        FfmpegAudioDecoder d = (FfmpegAudioDecoder) decoder;
        
        // Forçamos o encoding PCM_FLOAT para garantir que o fluxo passe pelos AudioProcessors
        // sem ser confundido com formatos comprimidos (como AC3 que usa ID 5).
        int encoding = C.ENCODING_PCM_FLOAT;
        android.util.Log.d("FfmpegRenderer", ">>> Output Format: rate=" + d.sampleRate + ", channels=" + d.channelCount + ", encoding=" + encoding);

        return new Format.Builder()
                .setSampleMimeType(MimeTypes.AUDIO_RAW)
                .setChannelCount(d.channelCount)
                .setSampleRate(d.sampleRate)
                .setPcmEncoding(encoding)
                .build();
    }
}