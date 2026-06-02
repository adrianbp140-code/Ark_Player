#ifndef PCM_FEEDER_HPP
#define PCM_FEEDER_HPP

#include <cstdint>
#include <vector>
#include <atomic>

class PcmFeeder {
public:
    enum class Encoding {
        PCM_16BIT = 2,
        PCM_24BIT_PACKED = 3,
        PCM_FLOAT = 4,
        PCM_32BIT = 32
    };

    struct Config {
        int sampleRate;
        int channels;
        int sourceDepth;    // 16, 24, 32
        Encoding encoding;
        int hwSubslotSize;  // 2, 3, 4 (bytes)
        bool forceMsbAlign; // Quirk
        bool forceLsbAlign; // Quirk
    };

    static void process(const uint8_t* src, size_t srcSize, std::vector<uint8_t>& dst, const Config& config);

private:
    static void pack16to16(const uint8_t* src, size_t samples, uint8_t* dst);
    static void pack16to24(const uint8_t* src, size_t samples, uint8_t* dst);
    static void pack16to32(const uint8_t* src, size_t samples, uint8_t* dst, bool msbAlign);
    static void pack24to24(const uint8_t* src, size_t samples, uint8_t* dst);
    static void pack24to32(const uint8_t* src, size_t samples, uint8_t* dst, bool msbAlign);
    static void pack32to32(const uint8_t* src, size_t samples, uint8_t* dst);
    static void pack32to24(const uint8_t* src, size_t samples, uint8_t* dst);
    static void packFloatTo16(const float* src, size_t samples, uint8_t* dst);
    static void packFloatTo24(const float* src, size_t samples, uint8_t* dst);
    static void packFloatTo32(const float* src, size_t samples, uint8_t* dst, bool msbAlign);
};

#endif // PCM_FEEDER_HPP
