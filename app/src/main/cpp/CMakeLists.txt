cmake_minimum_required(VERSION 3.22.1)

project("audioplayer")



# Configuração das bibliotecas FFmpeg (Caminhos Manuais conforme USER)
set(FFMPEG_INCLUDE_DIR ${CMAKE_CURRENT_SOURCE_DIR}/ffmpeg/include)
set(FFMPEG_LIB_DIR ${CMAKE_CURRENT_SOURCE_DIR}/ffmpeg/${ANDROID_ABI}/lib)
set(FFMPEG_LIBS swresample avcodec avutil avformat avfilter)

foreach(LIB ${FFMPEG_LIBS})
    add_library(${LIB} SHARED IMPORTED)
    set_target_properties(${LIB} PROPERTIES IMPORTED_LOCATION ${FFMPEG_LIB_DIR}/lib${LIB}.so)
endforeach()

# Empacotando tudo num único .so magistral (exojni para compatibilidade com Media3)
add_library(
        exojni
        SHARED
        FfmpegJni.cpp
        PcmFeeder.cpp
        NativeResampler.cpp
)

# Includes para FFmpeg
target_include_directories(exojni PRIVATE 
        ${FFMPEG_INCLUDE_DIR}
)

target_compile_options(exojni PRIVATE -fvisibility=hidden -pthread)

find_library(log-lib log)

target_link_libraries(exojni ${log-lib} ${FFMPEG_LIBS})
