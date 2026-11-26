cmake_minimum_required(VERSION 3.22)
project(streamy_lame)

# encoder-only libmp3lame 4.1beta1. The decoder (mpglib) is not vendored and
# mpglib_interface.c is left out, so the glob below is exactly the encoder. The vector/
# SIMD sources are not vendored either: config.h has HAVE_SSE2/AVX2/AVX512/NEON_INTRINSICS
# undefined, so the scalar C paths are used (see the note at the top of config.h).
file(GLOB LAME_SOURCES "${CMAKE_CURRENT_SOURCE_DIR}/lame/libmp3lame/*.c")

add_library(mp3lame_static STATIC ${LAME_SOURCES})
target_include_directories(mp3lame_static PUBLIC
        ${CMAKE_CURRENT_SOURCE_DIR}/lame/libmp3lame
        ${CMAKE_CURRENT_SOURCE_DIR}/lame/include)

# LAME sources gate config.h inclusion on -DHAVE_CONFIG_H (matches the autoconf Makefile).
# config.h defines STDC_HEADERS, the ieee754_float32_t typedef, etc.
target_compile_definitions(mp3lame_static PRIVATE HAVE_CONFIG_H)
# LAME generates a lot of inline-related noise; keep warnings off so the build log stays readable.
target_compile_options(mp3lame_static PRIVATE -w)

add_library(streamy_lame SHARED lame_jni.cpp)
target_link_libraries(streamy_lame mp3lame_static log)
