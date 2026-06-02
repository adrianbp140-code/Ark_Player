#ifndef NATIVE_RESAMPLER_H
#define NATIVE_RESAMPLER_H

#include <vector>

class NativeResampler {
public:
    NativeResampler(int numTaps, float cutoff, int factor);
    ~NativeResampler();

    /**
     * Processa o downsampling estéreo.
     * @param input Buffer de entrada (Float interleaved estéreo)
     * @param inputSize Tamanho em floats (frames * 2)
     * @param output Buffer de saída
     * @return Número de floats gravados no output
     */
    int process(const float* input, int inputSize, float* output);
    void flush();

private:
    int num_taps;
    int decimation_factor;
    std::vector<float> fir_coeffs;
    std::vector<float> history_l;
    std::vector<float> history_r;
    int history_ptr;
    int sample_counter;

    void designFilter(float cutoff);
};

#endif // NATIVE_RESAMPLER_H
