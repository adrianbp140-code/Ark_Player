#include "FfmpegResampler.h"
#include <jni.h>
#include <android/log.h>
#include <map>
#include <mutex>
#include <algorithm>

#define TAG "FfmpegResampler"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)

// Constantes de Encoding do Media3 (ExoPlayer)
#define ENCODING_PCM_16BIT 2
#define ENCODING_PCM_24BIT 536870912
#define ENCODING_PCM_32BIT 805306368
#define ENCODING_PCM_FLOAT 4

static std::map<jlong, FfmpegResampler*> resamplers;
static std::mutex resamplerMutex;

FfmpegResampler::FfmpegResampler() : swr_ctx(nullptr), in_rate(0), out_rate(0), in_ch(0), out_ch(0) {
    memset(&in_layout, 0, sizeof(in_layout));
    memset(&out_layout, 0, sizeof(out_layout));
}

FfmpegResampler::~FfmpegResampler() {
    if (swr_ctx) {
        swr_free(&swr_ctx);
    }
    av_channel_layout_uninit(&in_layout);
    av_channel_layout_uninit(&out_layout);
}

bool FfmpegResampler::init(int inSampleRate, int outSampleRate, int inChannels, int outChannels) {
    in_rate = inSampleRate;
    out_rate = outSampleRate;
    in_ch = inChannels;
    out_ch = outChannels;

    if (swr_ctx) swr_free(&swr_ctx);
    av_channel_layout_uninit(&in_layout);
    av_channel_layout_uninit(&out_layout);

    // Configuração Moderna de Layout de Canais
    av_channel_layout_default(&in_layout, in_ch);
    if (in_layout.order == AV_CHANNEL_ORDER_UNSPEC && in_ch > 0) {
        // Fallback para layouts desconhecidos (ex: Atmos 12 canais)
        in_layout.order = AV_CHANNEL_ORDER_NATIVE;
        in_layout.nb_channels = in_ch;
        in_layout.u.mask = (1ULL << in_ch) - 1;
    }

    av_channel_layout_default(&out_layout, out_ch);

    int ret = swr_alloc_set_opts2(&swr_ctx,
                                  &out_layout, AV_SAMPLE_FMT_FLT, out_rate,
                                  &in_layout,  AV_SAMPLE_FMT_FLT, in_rate,
                                  0, nullptr);

    if (ret < 0 || !swr_ctx) {
        LOGE("Erro crítico: Falha ao alocar SwrContext (code %d)", ret);
        return false;
    }

    // Configurações de alta fidelidade
    av_opt_set_int(swr_ctx, "filter_type", SWR_FILTER_TYPE_KAISER, 0);
    av_opt_set_int(swr_ctx, "kaiser_beta", 12, 0);
    av_opt_set_int(swr_ctx, "precision", 28, 0);
    av_opt_set_int(swr_ctx, "dither_method", SWR_DITHER_TRIANGULAR, 0);

    ret = swr_init(swr_ctx);
    if (ret < 0) {
        LOGE("Erro crítico: swr_init falhou (code %d)", ret);
        return false;
    }

    LOGI("Motor FFmpeg Ativado: %d Hz (%d ch) -> %d Hz (%d ch) [Kaiser]", in_rate, in_ch, out_rate, out_ch);
    return true;
}

int FfmpegResampler::process(const float* input, int inputFrames, float* output, int max_safe_out_frames) {
    if (!swr_ctx) return 0;

    const uint8_t* in_data[1] = {(const uint8_t*)input};
    uint8_t* out_data[1] = {(uint8_t*)output};

    // Força o FFmpeg a respeitar o limite de memória calculado no JNI
    int written = swr_convert(swr_ctx, 
                              out_data, max_safe_out_frames,
                              in_data, inputFrames);

    if (written < 0) {
        LOGE("Erro no swr_convert: %d", written);
        return 0;
    }

    return written * out_ch; 
}

void FfmpegResampler::flush() {
    if (swr_ctx) {
        swr_init(swr_ctx);
    }
}

// ============================================================================
// JNI BRIDGES
// ============================================================================

extern "C" JNIEXPORT jlong JNICALL
Java_com_arkplayer_playback_StandardDownmixProcessor_nativeResampleInit(JNIEnv *env, jobject thiz, jint inRate, jint outRate, jint channels) {
    FfmpegResampler *resampler = new FfmpegResampler();
    // Forçamos saída estéreo para o mixer padrão do Android
    if (resampler->init(inRate, outRate, channels, 2)) {
        std::lock_guard<std::mutex> lock(resamplerMutex);
        resamplers[(jlong)resampler] = resampler;
        return (jlong)resampler;
    }
    delete resampler;
    return 0;
}

// Função auxiliar para converter buffers PCM para Float no C++ com segurança matemática
static void convertPcmToFloat(const uint8_t* src, float* dst, int frames, int channels, int encoding) {
    int samples = frames * channels;
    if (encoding == ENCODING_PCM_16BIT) {
        const int16_t* s = (const int16_t*)src;
        for (int i = 0; i < samples; i++) dst[i] = s[i] / 32768.0f;
    } else if (encoding == ENCODING_PCM_32BIT) {
        const int32_t* s = (const int32_t*)src;
        for (int i = 0; i < samples; i++) dst[i] = s[i] / 2147483648.0f;
    } else if (encoding == ENCODING_PCM_24BIT) {
        for (int i = 0; i < samples; i++) {
            // RIGOR: Cast do MSB para int8_t garante a preservação do sinal (Sign Extension)
            int32_t val = (src[i * 3] << 8) | 
                          (src[i * 3 + 1] << 16) | 
                          ((int8_t)src[i * 3 + 2] << 24);
            dst[i] = val / 2147483648.0f;
        }
    } else if (encoding == ENCODING_PCM_FLOAT) {
        memcpy(dst, src, samples * sizeof(float));
    }
}

extern "C" JNIEXPORT jint JNICALL
Java_com_arkplayer_playback_StandardDownmixProcessor_nativeResampleProcessBuffer(
    JNIEnv *env, jobject thiz, jlong handle, jobject inputBuffer, jint inputOffset, jint inputLen, jint encoding, jobject outputBuffer) {
    
    FfmpegResampler *resampler = (FfmpegResampler*)handle;
    if (!resampler) return 0;

    uint8_t *inPtr = (uint8_t*)env->GetDirectBufferAddress(inputBuffer);
    float *outPtr = (float*)env->GetDirectBufferAddress(outputBuffer);

    // CÁLCULO DE MEMÓRIA EXECUTADO AQUI ONDE O 'env' EXISTE
    jlong outputCapacityBytes = env->GetDirectBufferCapacity(outputBuffer);
    int max_safe_out_frames = (int)(outputCapacityBytes / (sizeof(float) * resampler->out_ch));

    if (!inPtr || !outPtr) return 0;

    inPtr += inputOffset;

    int bytesPerSample = 2;
    if (encoding == ENCODING_PCM_32BIT || encoding == ENCODING_PCM_FLOAT) bytesPerSample = 4;
    else if (encoding == ENCODING_PCM_24BIT) bytesPerSample = 3;

    int inputFrames = inputLen / (bytesPerSample * resampler->in_ch);
    int totalSamples = inputFrames * resampler->in_ch;
    
    const float* processInputPtr;
    
    if (encoding == ENCODING_PCM_FLOAT) {
        processInputPtr = reinterpret_cast<const float*>(inPtr);
    } else {
        if (resampler->internal_buffer.size() < static_cast<size_t>(totalSamples)) {
            resampler->internal_buffer.resize(totalSamples);
        }
        convertPcmToFloat(inPtr, resampler->internal_buffer.data(), inputFrames, resampler->in_ch, encoding);
        processInputPtr = resampler->internal_buffer.data();
    }

    // Passa o limite seguro de frames para o motor
    int writtenFloats = resampler->process(processInputPtr, inputFrames, outPtr, max_safe_out_frames);

    for (int i = 0; i < writtenFloats; i++) {
        outPtr[i] = std::max(-1.0f, std::min(1.0f, outPtr[i]));
    }

    return writtenFloats;
}

extern "C" JNIEXPORT void JNICALL
Java_com_arkplayer_playback_StandardDownmixProcessor_nativeResampleFlush(JNIEnv *env, jobject thiz, jlong handle) {
    FfmpegResampler *resampler = (FfmpegResampler*)handle;
    if (resampler) resampler->flush();
}

extern "C" JNIEXPORT void JNICALL
Java_com_arkplayer_playback_StandardDownmixProcessor_nativeResampleClose(JNIEnv *env, jobject thiz, jlong handle) {
    FfmpegResampler *resampler = (FfmpegResampler*)handle;
    if (resampler) {
        std::lock_guard<std::mutex> lock(resamplerMutex);
        resamplers.erase((jlong)resampler);
        delete resampler;
    }
}
