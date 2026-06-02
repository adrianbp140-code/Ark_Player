package androidx.media3.decoder.ffmpeg;

import androidx.media3.common.MediaLibraryInfo;
import androidx.media3.common.util.LibraryLoader;

/**
 * Ponte Java para as bibliotecas nativas FFmpeg/JNI do Ark Player.
 *
 * Observação:
 * - "exojni" precisa conter as implementações JNI de FfmpegJni.cpp.
 * - avutil/avcodec/swresample são usados pelo decoder e pelo resampler.
 * - avformat/avfilter não são obrigatórios aqui, a menos que seu C++ realmente
 * linke
 * dinamicamente contra essas libs no mesmo módulo.
 */
public final class FfmpegLibrary {

    static {
        MediaLibraryInfo.registerModule("goog.exo.ffmpeg");
    }

    private static final LibraryLoader LOADER = new LibraryLoader(
            "exojni",
            "avutil",
            "avcodec",
            "swresample") {
        @Override
        protected void loadLibrary(String name) {
            System.loadLibrary(name);
        }
    };

    private FfmpegLibrary() {
        // Utility class.
    }

    /**
     * Retorna true se todas as libs nativas necessárias foram carregadas.
     */
    public static boolean isAvailable() {
        return LOADER.isAvailable();
    }

    /**
     * Versão FFmpeg retornada pelo JNI.
     */
    public static native String ffmpegGetVersion();

    /**
     * Reservado para feature flags nativas.
     */
    public static native int ffmpegGetFeatures();

    /**
     * Consulta nativa via avcodec_find_decoder_by_name().
     */
    public static native boolean ffmpegHasDecoder(String codecName);
}