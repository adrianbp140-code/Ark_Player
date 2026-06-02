#include <jni.h>
#include <android/log.h>
#include <stdlib.h>
#include <string.h>
#include <math.h>

extern "C" {
#include <libavcodec/avcodec.h>
#include <libavutil/avutil.h>
#include <libavutil/channel_layout.h>
#include <libavutil/opt.h>
#include <libswresample/swresample.h>
}

#define TAG "FfmpegJni"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

typedef struct {
    AVCodecContext *codec_context;
    SwrContext *swr_context;
    AVFrame *frame;
    AVPacket *packet;
    bool output_float;
    int current_in_rate;
    int current_out_rate;
    // Campos para decodificação DSD nativa (sem codec FFmpeg)
    bool is_dsd_raw;
    bool is_dsd_msb;    // true = DFF (MSB), false = DSF (LSB)
    int  dsd_in_rate;   // Taxa DSD bruta (ex: 2822400)
    int  dsd_out_rate;  // Taxa PCM final (ex: 176400)
    int  dsd_channels;
    int  dsd_block_size; // Bytes por canal por bloco DSF (ex: 4096)
    // Pipeline de decimação multi-estágio com LPF Kaiser
    int  dsd_intermediate_rate; // Taxa intermediária pós box-filter (ex: 352800)
    SwrContext *dsd_swr_context; // SwrContext para resample + LPF + downmix
    float *dsd_temp_buffer;     // Buffer intermediário para PCM 352.8kHz
    int    dsd_temp_capacity;   // Capacidade em floats
    // Buffer de pendências DSD para alinhar ao block_size
    uint8_t* dsd_pending;
    int dsd_pending_size;
    int dsd_pending_capacity;
} FfmpegDecoderContext;

extern "C" JNIEXPORT jstring JNICALL
Java_androidx_media3_decoder_ffmpeg_FfmpegLibrary_ffmpegGetVersion(JNIEnv *env, jclass clazz) {
    return env->NewStringUTF(av_version_info());
}

extern "C" JNIEXPORT jint JNICALL
Java_androidx_media3_decoder_ffmpeg_FfmpegLibrary_ffmpegGetFeatures(JNIEnv *env, jclass clazz) {
    return 0;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_androidx_media3_decoder_ffmpeg_FfmpegLibrary_ffmpegHasDecoder(JNIEnv *env, jclass clazz, jstring name) {
    const char *codec_name = env->GetStringUTFChars(name, nullptr);
    const AVCodec *codec = avcodec_find_decoder_by_name(codec_name);
    env->ReleaseStringUTFChars(name, codec_name);
    return codec != nullptr ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jlong JNICALL
Java_androidx_media3_decoder_ffmpeg_FfmpegAudioDecoder_ffmpegInitialize(
    JNIEnv *env, jobject thiz, jstring name, jbyteArray extra_data, jboolean output_float, jint sample_rate, jint channel_count) {
    
    const char *codec_name = env->GetStringUTFChars(name, nullptr);

    // SUPORTE DSD NATIVO: sem codec FFmpeg, conversão própria
    bool is_dsd = (strcmp(codec_name, "dsd_lsb") == 0 || strcmp(codec_name, "dsd_msb") == 0);
    bool is_dsd_msb = (strcmp(codec_name, "dsd_msb") == 0);

    const AVCodec *codec = nullptr;
    if (!is_dsd) {
        codec = avcodec_find_decoder_by_name(codec_name);
        if (!codec) {
            LOGE("Codec não encontrado: %s", codec_name);
            env->ReleaseStringUTFChars(name, codec_name);
            return 0;
        }
    }

    FfmpegDecoderContext *ctx = (FfmpegDecoderContext *)calloc(1, sizeof(FfmpegDecoderContext));
    if (!ctx) {
        env->ReleaseStringUTFChars(name, codec_name);
        return 0;
    }

    if (is_dsd) {
        ctx->is_dsd_raw    = true;
        ctx->is_dsd_msb    = is_dsd_msb;
        ctx->dsd_in_rate   = sample_rate;
        ctx->dsd_channels  = channel_count;
        ctx->output_float  = output_float;

        // Lê blockSize dos dados de inicialização do DsfExtractor (4 bytes LE)
        int block_size = 4096;
        if (extra_data != nullptr) {
            jsize len = env->GetArrayLength(extra_data);
            if (len >= 4) {
                jbyte *ed = env->GetByteArrayElements(extra_data, nullptr);
                block_size = ((uint8_t)ed[0])        |
                             ((uint8_t)ed[1] << 8)   |
                             ((uint8_t)ed[2] << 16)  |
                             ((uint8_t)ed[3] << 24);
                env->ReleaseByteArrayElements(extra_data, ed, JNI_ABORT);
            }
        }
        ctx->dsd_block_size = (block_size > 0 && block_size % 4 == 0) ? block_size : 4096;

        // ═══════════════════════════════════════════════════════════════════
        // PIPELINE DSD: Expansão Bit-Perfect 1-bit -> 32-bit Float a 2.8MHz
        // ═══════════════════════════════════════════════════════════════════
        // Estágio 1: Expansão cronológica 1-bit → Float (+1/-1) a 2.8MHz
        //            + Downmix ITU-R BS.775 manual (5.1→Stereo)
        // Estágio 2: SwrContext (Kaiser, β=12) → decimação com LPF dinâmico
        //            (apenas resample, SEM downmix — já é stereo)
        //
        // Tabela LPF (Filtro Passa-Baixas):
        //   DSD64  (2.8MHz) → 88.2kHz  → LPF 30kHz
        //   DSD128 (5.6MHz) → 176.4kHz → LPF 50kHz
        //   ≤44.1kHz                    → LPF 24kHz
        // ═══════════════════════════════════════════════════════════════════
        ctx->dsd_intermediate_rate = sample_rate;       // 2822400 Hz
        ctx->dsd_out_rate          = sample_rate / 32;  // 88200 Hz (DSD64)

        // LPF dinâmico baseado na taxa de saída
        double lpf_freq;
        if (ctx->dsd_out_rate <= 44100) {
            lpf_freq = 24000.0;   // ≤44.1kHz → 24kHz
        } else if (ctx->dsd_out_rate <= 88200) {
            lpf_freq = 30000.0;   // 88.2kHz (DSD64) → 30kHz
        } else {
            lpf_freq = 50000.0;   // 176.4kHz+ (DSD128+) → 50kHz
        }

        // O downmix ITU manual acontece ANTES do SwrContext,
        // então o SwrContext recebe SEMPRE stereo (2ch)
        int swr_ch = (channel_count > 2) ? 2 : channel_count;

        AVChannelLayout swr_in_layout, swr_out_layout;
        av_channel_layout_default(&swr_in_layout, swr_ch);
        av_channel_layout_default(&swr_out_layout, swr_ch);

        swr_alloc_set_opts2(&ctx->dsd_swr_context,
                           &swr_out_layout, AV_SAMPLE_FMT_FLT, ctx->dsd_out_rate,
                           &swr_in_layout,  AV_SAMPLE_FMT_FLT, ctx->dsd_intermediate_rate,
                           0, nullptr);

        if (ctx->dsd_swr_context) {
            // Filtro Kaiser audiófilo ultra-steep: beta=16 → -140dB stopband, precision=33 → transição íngreme
            av_opt_set_int(ctx->dsd_swr_context, "filter_type", SWR_FILTER_TYPE_KAISER, 0);
            av_opt_set_int(ctx->dsd_swr_context, "kaiser_beta", 16, 0);
            // cutoff normalizado = lpf_freq / (out_rate / 2)
            // Ex DSD64: 30000 / 44100 ≈ 0.680
            // Ex DSD128: 50000 / 88200 ≈ 0.567
            double cutoff = lpf_freq / ((double)ctx->dsd_out_rate / 2.0);
            if (cutoff > 0.97) cutoff = 0.97; // Clamp de segurança
            av_opt_set_double(ctx->dsd_swr_context, "cutoff", cutoff, 0);
            av_opt_set_int(ctx->dsd_swr_context, "precision", 33, 0);

            if (swr_init(ctx->dsd_swr_context) < 0) {
                LOGE("Falha ao inicializar SwrContext DSD LPF!");
                swr_free(&ctx->dsd_swr_context);
                ctx->dsd_swr_context = nullptr;
            }
        }

        // O buffer intermediário agora precisa de comportar 8 Floats por cada byte lido
        ctx->dsd_temp_capacity = ctx->dsd_block_size * 8 * swr_ch;
        ctx->dsd_temp_buffer   = (float *)calloc(ctx->dsd_temp_capacity, sizeof(float));

        LOGI("DSD nativo: %s | %d Hz → 1-bit expand → %d Hz → ITU downmix %dch→%dch → Kaiser LPF %.0fkHz → %d Hz | block=%d",
             codec_name, sample_rate, ctx->dsd_intermediate_rate,
             channel_count, swr_ch, lpf_freq / 1000.0, ctx->dsd_out_rate, ctx->dsd_block_size);

        // Inicializa buffer de pendências DSD
        ctx->dsd_pending_capacity = ctx->dsd_block_size * ctx->dsd_channels * 4;
        ctx->dsd_pending_size = 0;
        ctx->dsd_pending = (uint8_t*)malloc(ctx->dsd_pending_capacity);

        env->ReleaseStringUTFChars(name, codec_name);
        return (jlong)ctx;
    }

    env->ReleaseStringUTFChars(name, codec_name);

    ctx->codec_context = avcodec_alloc_context3(codec);
    if (!ctx->codec_context) {
        free(ctx);
        return 0;
    }

    ctx->output_float = output_float;
    ctx->current_in_rate = 0;
    ctx->current_out_rate = 0;
    ctx->codec_context->sample_rate = sample_rate;
    // Configuração de canais para compatibilidade cross-version
    ctx->codec_context->ch_layout.nb_channels = channel_count;
    av_channel_layout_default(&ctx->codec_context->ch_layout, channel_count);

    if (extra_data) {
        jsize size = env->GetArrayLength(extra_data);
        ctx->codec_context->extradata = (uint8_t *)av_mallocz(size + AV_INPUT_BUFFER_PADDING_SIZE);
        env->GetByteArrayRegion(extra_data, 0, size, (jbyte *)ctx->codec_context->extradata);
        ctx->codec_context->extradata_size = size;
        LOGI("Extradata presente, tamanho: %d bytes", size);
    } else {
        LOGI("Sem extradata fornecido para o codec: %s", codec_name);
    }

    int open_ret = avcodec_open2(ctx->codec_context, codec, nullptr);
    if (open_ret < 0) {
        char errbuf[128];
        av_strerror(open_ret, errbuf, sizeof(errbuf));
        LOGE("Erro ao abrir codec: %s, codigo: %d, detalhe: %s", codec_name, open_ret, errbuf);
        avcodec_free_context(&ctx->codec_context);
        free(ctx);
        return 0;
    }

    ctx->frame = av_frame_alloc();
    ctx->packet = av_packet_alloc();
    ctx->swr_context = nullptr;

    LOGI("FfmpegAudioDecoder inicializado para: %s (Float: %s)", codec_name, output_float ? "Sim" : "Não");
    return (jlong)ctx;
}

extern "C" JNIEXPORT void JNICALL
Java_androidx_media3_decoder_ffmpeg_FfmpegAudioDecoder_ffmpegRelease(JNIEnv *env, jobject thiz, jlong handle) {
    FfmpegDecoderContext *ctx = (FfmpegDecoderContext *)handle;
    if (ctx) {
        if (ctx->codec_context) avcodec_free_context(&ctx->codec_context);
        if (ctx->swr_context) swr_free(&ctx->swr_context);
        if (ctx->dsd_swr_context) swr_free(&ctx->dsd_swr_context);
        if (ctx->dsd_temp_buffer) free(ctx->dsd_temp_buffer);
        if (ctx->frame) av_frame_free(&ctx->frame);
        if (ctx->packet) av_packet_free(&ctx->packet);
        if (ctx->dsd_pending) free(ctx->dsd_pending);
        free(ctx);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_androidx_media3_decoder_ffmpeg_FfmpegAudioDecoder_ffmpegFlush(JNIEnv *env, jobject thiz, jlong handle) {
    FfmpegDecoderContext *ctx = (FfmpegDecoderContext *)handle;
    if (ctx && ctx->codec_context) {
        avcodec_flush_buffers(ctx->codec_context);
    }
    // Flush do SwrContext DSD para limpar delay interno do filtro Kaiser
    if (ctx && ctx->dsd_swr_context) {
        // Drena os samples residuais do filtro Kaiser (descarta)
        uint8_t dummy_out[4096];
        uint8_t *dummy_ptr = dummy_out;
        swr_convert(ctx->dsd_swr_context, &dummy_ptr, 1024, nullptr, 0);
    }
}

extern "C" JNIEXPORT jint JNICALL
Java_androidx_media3_decoder_ffmpeg_FfmpegAudioDecoder_ffmpegDecode(
    JNIEnv *env, jobject thiz, jlong handle, jobject input_buffer, jint input_size, jobject output_buffer) {
    
    FfmpegDecoderContext *ctx = (FfmpegDecoderContext *)handle;
    if (!ctx) return -1;

    uint8_t *input_data  = (uint8_t *)env->GetDirectBufferAddress(input_buffer);
    uint8_t *output_data = (uint8_t *)env->GetDirectBufferAddress(output_buffer);
    jlong output_capacity = env->GetDirectBufferCapacity(output_buffer);

    // ══ CAMINHO DSD NATIVO (÷8 box-filter + SwrContext Kaiser LPF 50kHz) ══════
    if (ctx->is_dsd_raw) {
        // Garante capacidade no buffer de pendências
        if (ctx->dsd_pending_size + input_size > ctx->dsd_pending_capacity) {
            ctx->dsd_pending_capacity = (ctx->dsd_pending_size + input_size) * 2;
            ctx->dsd_pending = (uint8_t*)realloc(ctx->dsd_pending, ctx->dsd_pending_capacity);
        }

        // Append dos novos dados
        memcpy(ctx->dsd_pending + ctx->dsd_pending_size, input_data, input_size);
        ctx->dsd_pending_size += input_size;

        int ch             = ctx->dsd_channels;
        int physical_block = ctx->dsd_block_size;          // 4096
        int cycle_size     = physical_block * ch;

        // Agora trabalha só com ciclos completos presentes no pending buffer
        int num_cycles = ctx->dsd_pending_size / cycle_size;
        // ✅ BUG 3 FIX: ainda não há dados suficientes para um ciclo completo
        if (num_cycles == 0) {
            // Não gera áudio, não consome pending, apenas aguarda mais dados
            return 0;
        } 

        uint8_t *dsd_data = ctx->dsd_pending;

        // Com ÷8: cada byte DSD → 1 sample float → block_size samples por canal
        int samples_per_block = physical_block;

        // Se SwrContext não está disponível, fallback para ÷32 simples (degradado)
        if (!ctx->dsd_swr_context) {
            LOGE("DSD: SwrContext indisponível! Fallback para ÷32 sem LPF.");
            // Fallback: box filter ÷32 direto (sem LPF — ruído alto)
            int out_ch = (ch > 2) ? 2 : ch;
            int spb_fallback = physical_block / 4;
            float *out = (float *)output_data;
            int max_out_floats = (int)(output_capacity / sizeof(float));
            int written = 0;
            float pcm[16];
            for (int cyc = 0; cyc < num_cycles; cyc++) {
                int cycle_base = cyc * cycle_size;
                for (int s = 0; s < spb_fallback; s++) {
                    for (int c = 0; c < ch; c++) {
                        int base = cycle_base + c * physical_block + s * 4;
                        uint32_t bits = (uint32_t)((uint8_t)dsd_data[base]) |
                                        ((uint32_t)((uint8_t)dsd_data[base + 1]) << 8) |
                                        ((uint32_t)((uint8_t)dsd_data[base + 2]) << 16) |
                                        ((uint32_t)((uint8_t)dsd_data[base + 3]) << 24);
                        pcm[c] = (__builtin_popcount(bits) / 32.0f) * 2.0f - 1.0f;
                    }
                    if (ch >= 6 && out_ch == 2) {
                        // Atenuação anti-clipping (1 / 2.414) para preservar o headroom
                        float L = (pcm[0] + 0.707f * pcm[2] + 0.707f * pcm[4]) * 0.414f;
                        float R = (pcm[1] + 0.707f * pcm[2] + 0.707f * pcm[5]) * 0.414f;
                        if (written + 2 > max_out_floats) break;
                        out[written++] = (L > 1.0f) ? 1.0f : ((L < -1.0f) ? -1.0f : L);
                        out[written++] = (R > 1.0f) ? 1.0f : ((R < -1.0f) ? -1.0f : R);
                    } else {
                        for (int c = 0; c < out_ch; c++) {
                            if (written >= max_out_floats) break;
                            out[written++] = pcm[c];
                        }
                    }
                }
            }
            // Ganho D2P +6dB (fallback)
            const float d2p_gain = 2.0f;
            for (int i = 0; i < written; i++) {
                float s = out[i] * d2p_gain;
                if (s > 1.0f) s = 1.0f;
                else if (s < -1.0f) s = -1.0f;
                out[i] = s;
            }

            // Remove dados consumidos do buffer de pendências (Fallback)
            int consumed = num_cycles * cycle_size;
            if (consumed > 0) {
                memmove(ctx->dsd_pending, ctx->dsd_pending + consumed, ctx->dsd_pending_size - consumed);
                ctx->dsd_pending_size -= consumed;
            }

            return written * (int)sizeof(float);
        }

        // ═══ ESTÁGIO 1 (BIT-PERFECT PIPELINE): Expansão 1-bit → 2.8MHz Stereo ═══
        float *temp = ctx->dsd_temp_buffer;
        float *final_out = (float *)output_data;
        int max_final_floats = (int)(output_capacity / sizeof(float));
        int total_written = 0;
        int out_ch = (ch > 2) ? 2 : ch;
        float pcm[16]; 
        int temp_written = 0;

        for (int cyc = 0; cyc < num_cycles; cyc++) {
            int cycle_base = cyc * cycle_size;
            temp_written = 0;

            for (int s = 0; s < samples_per_block; s++) {
                // Expande 1 byte (8 bits) no eixo cronológico do tempo
                for (int b = 0; b < 8; b++) {
                    
                    // 1. Converte 1-bit PDM para Float Puros (+1.0 ou -1.0)
                    for (int c = 0; c < ch; c++) {
                        int offset = cycle_base + c * physical_block + s;
                        uint8_t byte_val = (uint8_t)dsd_data[offset];
                        // DSF é LSB first (1 << b). DFF é MSB first (0x80 >> b)
                        bool bit = ctx->is_dsd_msb ? (byte_val & (0x80 >> b)) : (byte_val & (1 << b));
                        pcm[c] = bit ? 1.0f : -1.0f;
                    }

                    // 2. Downmix ITU-R BS.775 manual operando nativamente a 2.8MHz
                    if (ch >= 6 && out_ch == 2) {
                        float L = (pcm[0] + 0.707f * pcm[2] + 0.707f * pcm[4]) * 0.414f;
                        float R = (pcm[1] + 0.707f * pcm[2] + 0.707f * pcm[5]) * 0.414f;
                        temp[temp_written++] = L;
                        temp[temp_written++] = R;
                    } else {
                        for (int c = 0; c < out_ch; c++) {
                            temp[temp_written++] = pcm[c];
                        }
                    }
                }
            }

            // ═══ ESTÁGIO 2: SwrContext Kaiser (2.8MHz → 88.2kHz) ═══════
            // O temp buffer entrega a onda DSD intacta para o FFmpeg
            int intermediate_samples = temp_written / out_ch; 
            const uint8_t *in_ptr = (const uint8_t *)temp;

            // Estima samples de saída: ratio × input + margem
            int max_out_samples = (int)(intermediate_samples *
                ((double)ctx->dsd_out_rate / (double)ctx->dsd_intermediate_rate) + 64);

            int remaining_space = (max_final_floats - total_written);
            int max_by_space = remaining_space / out_ch;
            if (max_out_samples > max_by_space) max_out_samples = max_by_space;
            if (max_out_samples <= 0) break;

            uint8_t *out_ptr = (uint8_t *)(final_out + total_written);
            int converted = swr_convert(ctx->dsd_swr_context,
                                        &out_ptr, max_out_samples,
                                        &in_ptr, intermediate_samples);

            if (converted > 0) {
                total_written += converted * out_ch;
            }
        }
        // ═══ ESTÁGIO 3: Ganho D2P +6dB (compensa atenuação natural DSD→PCM) ═══
        // DSD 1-bit após decimação tem ~6dB a menos que PCM. Fator = 10^(6/20) ≈ 2.0
        const float d2p_gain = 2.0f;
        for (int i = 0; i < total_written; i++) {
            float s = final_out[i] * d2p_gain;
            // Soft-clip: limita a [-1.0, +1.0] para evitar distorção digital
            if (s > 1.0f) s = 1.0f;
            else if (s < -1.0f) s = -1.0f;
            final_out[i] = s;
        }

        // Remove dados consumidos do buffer de pendências
        int consumed = num_cycles * cycle_size;
        if (consumed > 0) {
            memmove(ctx->dsd_pending, ctx->dsd_pending + consumed, ctx->dsd_pending_size - consumed);
            ctx->dsd_pending_size -= consumed;
        }

        return total_written * (int)sizeof(float);
    }
    // ── FIM CAMINHO DSD ───────────────────────────────────────────────────────

    if (!ctx->codec_context) return -1;

    // ── PCM ALIGNMENT: Alinha input ao block_align para evitar AVERROR_INVALIDDATA ──
    int block_align = ctx->codec_context->block_align;
    if (block_align > 1 && input_size % block_align != 0) {
        input_size = (input_size / block_align) * block_align;
        if (input_size <= 0) return 0; // Pacote menor que 1 frame, ignora
    }

    ctx->packet->data = input_data;
    ctx->packet->size = input_size;

    // ── SEND PACKET (com tratamento EAGAIN para TrueHD/multi-frame) ──
    int ret = avcodec_send_packet(ctx->codec_context, ctx->packet);
    bool packet_consumed = (ret >= 0);

    if (ret < 0 && ret != AVERROR(EAGAIN)) {
        char errbuf[128];
        av_strerror(ret, errbuf, sizeof(errbuf));
        LOGE("Erro ao enviar pacote para o codec: %d (%s), input_size=%d", ret, errbuf, input_size);
        return ret;
    }
    if (ret == AVERROR(EAGAIN)) {
        // TrueHD/MLP: buffer interno cheio, normal — drena frames primeiro
        LOGI("send_packet EAGAIN (draining frames antes de retry)");
    }

    // Leitura ativa da memória do Java para garantir sintonia estrita
    jclass clazz = env->GetObjectClass(thiz);
    jfieldID srField = env->GetFieldID(clazz, "sampleRate", "I");
    int java_sample_rate = env->GetIntField(thiz, srField);

    jfieldID bypassField = env->GetStaticFieldID(clazz, "bypassDownsample", "Z");
    jboolean bypass = env->GetStaticBooleanField(clazz, bypassField);

    AVSampleFormat out_fmt = ctx->output_float ? AV_SAMPLE_FMT_FLT : AV_SAMPLE_FMT_S32;
    int bytes_per_sample = av_get_bytes_per_sample(out_fmt);
    int total_data_size = 0;

    // ── DRAIN LOOP: Drena TODOS os frames disponíveis ──
    while (true) {
        ret = avcodec_receive_frame(ctx->codec_context, ctx->frame);
        if (ret == AVERROR(EAGAIN) || ret == AVERROR_EOF) {
            break; // Sem mais frames disponíveis
        }
        if (ret < 0) {
            char errbuf[128];
            av_strerror(ret, errbuf, sizeof(errbuf));
            LOGE("Erro ao receber frame do codec: %d (%s)", ret, errbuf);
            return ret;
        }

        LOGI("Frame decodificado: format=%d, channels=%d, nb_samples=%d, sr=%d",
             ctx->frame->format, ctx->frame->ch_layout.nb_channels,
             ctx->frame->nb_samples, ctx->frame->sample_rate);

        // Configuração dinâmica baseada no Bypass Shield
        int out_channels = bypass ? ctx->frame->ch_layout.nb_channels : 2;
        if (out_channels <= 0) out_channels = 2;
        int out_rate = (java_sample_rate > 0) ? java_sample_rate : ctx->frame->sample_rate;

        if (!bypass && out_rate > 192000) {
            out_rate = (out_rate % 44100 == 0) ? 176400 : 192000;
        }

        // Detecção dinâmica (Gapless/DASH): Recria o SWR se o stream mudar
        if (ctx->swr_context && (ctx->current_in_rate != ctx->frame->sample_rate || ctx->current_out_rate != out_rate)) {
            LOGI("Mudança de formato detectada! Recriando SwrContext: In(%d->%d), Out(%d->%d)",
                 ctx->current_in_rate, ctx->frame->sample_rate, ctx->current_out_rate, out_rate);
            swr_free(&ctx->swr_context);
            ctx->swr_context = nullptr;
        }

        if (!ctx->swr_context) {
            LOGI("Configurando SwrContext Interno: In(%d Hz, ch %d) -> Out(%d Hz, ch %d, fmt %d)",
                 ctx->frame->sample_rate, ctx->frame->ch_layout.nb_channels,
                 out_rate, out_channels, out_fmt);

            AVChannelLayout out_layout;
            av_channel_layout_default(&out_layout, out_channels);

            AVChannelLayout in_layout = ctx->frame->ch_layout;
            if (in_layout.order == AV_CHANNEL_ORDER_UNSPEC && in_layout.nb_channels > 0) {
                av_channel_layout_default(&in_layout, ctx->frame->ch_layout.nb_channels);
            }

            swr_alloc_set_opts2(&ctx->swr_context,
                               &out_layout, out_fmt, out_rate,
                               &in_layout, (AVSampleFormat)ctx->frame->format, ctx->frame->sample_rate,
                               0, nullptr);

            av_opt_set_int(ctx->swr_context, "filter_type", SWR_FILTER_TYPE_KAISER, 0);
            av_opt_set_int(ctx->swr_context, "kaiser_beta", 12, 0);
            av_opt_set_int(ctx->swr_context, "precision", 28, 0);

            if (!ctx->swr_context || swr_init(ctx->swr_context) < 0) {
                LOGE("Falha ao inicializar SwrContext interno! in_fmt=%d in_sr=%d in_ch=%d → out_fmt=%d out_sr=%d out_ch=%d",
                     ctx->frame->format, ctx->frame->sample_rate, ctx->frame->ch_layout.nb_channels,
                     out_fmt, out_rate, out_channels);
                av_frame_unref(ctx->frame);
                return -1;
            }

            LOGI("SwrContext OK: in_fmt=%d in_sr=%d in_ch=%d → out_fmt=%d out_sr=%d out_ch=%d",
                 ctx->frame->format, ctx->frame->sample_rate, ctx->frame->ch_layout.nb_channels,
                 out_fmt, out_rate, out_channels);

            ctx->current_in_rate = ctx->frame->sample_rate;
            ctx->current_out_rate = out_rate;
        }

        // Calcula espaço disponível no output buffer
        int remaining_capacity = output_capacity - total_data_size;
        int max_out_samples = remaining_capacity / (bytes_per_sample * out_channels);
        if (max_out_samples <= 0) {
            av_frame_unref(ctx->frame);
            break; // Buffer de saída cheio
        }

        // Conversão de áudio
        uint8_t *out_ptr = output_data + total_data_size;
        int out_samples = swr_convert(ctx->swr_context,
                                      &out_ptr,
                                      max_out_samples,
                                      (const uint8_t **)ctx->frame->data,
                                      ctx->frame->nb_samples);

        if (out_samples > 0) {
            total_data_size += out_samples * out_channels * bytes_per_sample;
        } else if (out_samples < 0) {
            LOGE("Erro no swr_convert: %d", out_samples);
        }

        av_frame_unref(ctx->frame);
    }

    // ── RETRY SEND: Se o pacote não foi consumido (EAGAIN), tenta agora que os frames foram drenados ──
    if (!packet_consumed) {
        ret = avcodec_send_packet(ctx->codec_context, ctx->packet);
        if (ret < 0 && ret != AVERROR(EAGAIN)) {
            char errbuf[128];
            av_strerror(ret, errbuf, sizeof(errbuf));
            LOGE("Erro ao re-enviar pacote: %d (%s)", ret, errbuf);
            // Não retorna erro fatal - já temos dados parciais
        }
        // EAGAIN no retry é normal para TrueHD (buffering de major sync frame)
        // Se temos dados decodificados, retorna-os. Senão retorna 0 (sem output).
    }

    return total_data_size;
}

extern "C" JNIEXPORT jint JNICALL
Java_androidx_media3_decoder_ffmpeg_FfmpegAudioDecoder_ffmpegGetSampleRate(JNIEnv *env, jobject thiz, jlong handle) {
    FfmpegDecoderContext *ctx = (FfmpegDecoderContext *)handle;
    if (!ctx) return 0;
    if (ctx->is_dsd_raw) return ctx->dsd_out_rate;  // taxa final (176400)
    if (ctx->codec_context) return ctx->codec_context->sample_rate;
    return 0;
}

extern "C" JNIEXPORT jint JNICALL
Java_androidx_media3_decoder_ffmpeg_FfmpegAudioDecoder_ffmpegGetChannelCount(JNIEnv *env, jobject thiz, jlong handle) {
    FfmpegDecoderContext *ctx = (FfmpegDecoderContext *)handle;
    if (!ctx) return 0;
    // DSD: sempre retorna estéreo (downmix feito pelo SwrContext)
    if (ctx->is_dsd_raw) return (ctx->dsd_channels > 2) ? 2 : ctx->dsd_channels;
    if (ctx->codec_context) return ctx->codec_context->ch_layout.nb_channels;
    return 0;
}
