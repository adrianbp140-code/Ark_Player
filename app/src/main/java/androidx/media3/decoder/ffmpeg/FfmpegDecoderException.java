package androidx.media3.decoder.ffmpeg;

import androidx.media3.decoder.DecoderException;

/**
 * Exceção específica do decoder FFmpeg do Ark Player.
 */
public final class FfmpegDecoderException extends DecoderException {

    public FfmpegDecoderException(String message) {
        super(message);
    }

    public FfmpegDecoderException(String message, Throwable cause) {
        super(message, cause);
    }
}