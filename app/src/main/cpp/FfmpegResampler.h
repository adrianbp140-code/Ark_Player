#ifndef ARKPLAYER_FFMPEGRESAMPLER_H
#define ARKPLAYER_FFMPEGRESAMPLER_H

extern "C" {
#include <libswresample/swresample.h>
#include <libavutil/opt.h>
#include <libavutil/channel_layout.h>
}

#include <vector>

class FfmpegResampler {
public:
    FfmpegResampler();
    ~FfmpegResampler();

    bool init(int inSampleRate, int outSampleRate, int inChannels, int outChannels);
    int process(const float* input, int inputFrames, float* output, int max_safe_out_frames);
    void flush();

    int in_rate;
    int out_rate;
    int in_ch;
    int out_ch;
    AVChannelLayout in_layout;
    AVChannelLayout out_layout;
    
    // Buffer temporário público para conversão de formato via JNI
    std::vector<float> internal_buffer;

private:
    SwrContext* swr_ctx;
};

#endif // ARKPLAYER_FFMPEGRESAMPLER_H
