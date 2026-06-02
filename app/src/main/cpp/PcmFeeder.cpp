#include "PcmFeeder.hpp"
#include <cstring>
#include <algorithm>

void PcmFeeder::process(const uint8_t* src, size_t srcSize, std::vector<uint8_t>& dst, const Config& config) {
    size_t samples = 0;
    
    if (config.encoding == Encoding::PCM_FLOAT || config.encoding == Encoding::PCM_32BIT) {
        samples = srcSize / 4;
    } else if (config.encoding == Encoding::PCM_24BIT_PACKED) {
        samples = srcSize / 3;
    } else if (config.encoding == Encoding::PCM_16BIT) {
        samples = srcSize / 2;
    }

    if (samples == 0) return;
    dst.resize(samples * config.hwSubslotSize);
    uint8_t* dptr = dst.data();

    if (config.encoding == Encoding::PCM_FLOAT) {
        const float* fsrc = reinterpret_cast<const float*>(src);
        if (config.hwSubslotSize == 4) packFloatTo32(fsrc, samples, dptr, config.forceMsbAlign);
        else if (config.hwSubslotSize == 3) packFloatTo24(fsrc, samples, dptr);
        else packFloatTo16(fsrc, samples, dptr);
    } else if (config.encoding == Encoding::PCM_16BIT) {
        if (config.hwSubslotSize == 4) pack16to32(src, samples, dptr, config.forceMsbAlign);
        else if (config.hwSubslotSize == 3) pack16to24(src, samples, dptr);
        else pack16to16(src, samples, dptr);
    } else if (config.encoding == Encoding::PCM_24BIT_PACKED) {
        if (config.hwSubslotSize == 4) pack24to32(src, samples, dptr, config.forceMsbAlign);
        else if (config.hwSubslotSize == 3) pack24to24(src, samples, dptr);
    } else if (config.encoding == Encoding::PCM_32BIT) {
        if (config.hwSubslotSize == 4) pack32to32(src, samples, dptr);
        else if (config.hwSubslotSize == 3) pack32to24(src, samples, dptr);
    }
}

void PcmFeeder::pack16to16(const uint8_t* src, size_t samples, uint8_t* dst) {
    std::memcpy(dst, src, samples * 2);
}

void PcmFeeder::pack16to24(const uint8_t* src, size_t samples, uint8_t* dst) {
    for (size_t i = 0; i < samples; ++i) {
        dst[0] = 0;
        dst[1] = src[0];
        dst[2] = src[1];
        src += 2;
        dst += 3;
    }
}

void PcmFeeder::pack16to32(const uint8_t* src, size_t samples, uint8_t* dst, bool msbAlign) {
    for (size_t i = 0; i < samples; ++i) {
        if (msbAlign) {
            dst[0] = 0;
            dst[1] = 0;
            dst[2] = src[0];
            dst[3] = src[1];
        } else {
            dst[0] = src[0];
            dst[1] = src[1];
            dst[2] = 0;
            dst[3] = 0;
        }
        src += 2;
        dst += 4;
    }
}

void PcmFeeder::pack24to32(const uint8_t* src, size_t samples, uint8_t* dst, bool msbAlign) {
    // RIGOR: O byte restante (padding) DEVE ser rigorosamente zerado para evitar jitter.
    for (size_t i = 0; i < samples; ++i) {
        if (msbAlign) {
            // Little Endian: [0x00, LSB, MID, MSB] -> MSB Aligned em slot de 32-bit
            dst[0] = 0; 
            dst[1] = src[0];
            dst[2] = src[1];
            dst[3] = src[2];
        } else {
            // Little Endian: [LSB, MID, MSB, 0x00] -> LSB Aligned
            dst[0] = src[0];
            dst[1] = src[1];
            dst[2] = src[2];
            dst[3] = 0;
        }
        src += 3;
        dst += 4;
    }
}

void PcmFeeder::pack24to24(const uint8_t* src, size_t samples, uint8_t* dst) {
    std::memcpy(dst, src, samples * 3);
}

void PcmFeeder::pack32to32(const uint8_t* src, size_t samples, uint8_t* dst) {
    std::memcpy(dst, src, samples * 4);
}

void PcmFeeder::pack32to24(const uint8_t* src, size_t samples, uint8_t* dst) {
    // Para converter de 32 bits Int para 24 bits, nós ignoramos o byte menos significativo (LSB)
    for (size_t i = 0; i < samples; ++i) {
        dst[0] = src[1];
        dst[1] = src[2];
        dst[2] = src[3];
        src += 4;
        dst += 3;
    }
}

void PcmFeeder::packFloatTo16(const float* src, size_t samples, uint8_t* dst) {
    for (size_t i = 0; i < samples; ++i) {
        float f = std::clamp(*src, -1.0f, 1.0f);
        int16_t val = static_cast<int16_t>(f * (f < 0 ? 32768.0f : 32767.0f));
        dst[0] = val & 0xFF;
        dst[1] = (val >> 8) & 0xFF;
        src++;
        dst += 2;
    }
}

void PcmFeeder::packFloatTo24(const float* src, size_t samples, uint8_t* dst) {
    for (size_t i = 0; i < samples; ++i) {
        float f = *src++;
        // SINCERIDADE: Clamp rigoroso para evitar wrap-around em 24-bit
        if (f > 1.0f) f = 1.0f;
        else if (f < -1.0f) f = -1.0f;

        // Arredondamento melhora a relação sinal-ruído (SNR) comparado à truncagem simples
        int32_t val;
        if (f >= 0) {
            val = static_cast<int32_t>(f * 8388607.0f + 0.5f);
        } else {
            val = static_cast<int32_t>(f * 8388608.0f - 0.5f);
        }

        dst[0] = val & 0xFF;
        dst[1] = (val >> 8) & 0xFF;
        dst[2] = (val >> 16) & 0xFF;
        dst += 3;
    }
}

void PcmFeeder::packFloatTo32(const float* src, size_t samples, uint8_t* dst, bool msbAlign) {
    for (size_t i = 0; i < samples; ++i) {
        float f = *src++;
        if (f > 1.0f) f = 1.0f;
        else if (f < -1.0f) f = -1.0f;

        if (msbAlign) {
            // Little Endian MSB Aligned: [0x00, LSB, MID, MSB]
            int32_t val24 = static_cast<int32_t>(f * (f < 0 ? 8388608.0f : 8388607.0f) + (f >= 0 ? 0.5f : -0.5f));
            dst[0] = 0;
            dst[1] = val24 & 0xFF;
            dst[2] = (val24 >> 8) & 0xFF;
            dst[3] = (val24 >> 16) & 0xFF;
        } else {
            // Full 32-bit: [LSB, MID, MSB, TOP]
            int32_t val32 = static_cast<int32_t>(f * (f < 0 ? 2147483648.0f : 2147483647.0f) + (f >= 0 ? 0.5f : -0.5f));
            dst[0] = val32 & 0xFF;
            dst[1] = (val32 >> 8) & 0xFF;
            dst[2] = (val32 >> 16) & 0xFF;
            dst[3] = (val32 >> 24) & 0xFF;
        }
        dst += 4;
    }
}
