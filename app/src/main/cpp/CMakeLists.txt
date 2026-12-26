cmake_minimum_required(VERSION 3.22.1)
project(miplay_jni C)

add_library(miplay_jni SHARED miplay_jni.c)

target_link_directories(miplay_jni PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}"
)
target_link_options(miplay_jni PRIVATE "-Wl,-z,max-page-size=16384")
target_link_libraries(miplay_jni
    miplay_core
    log
)
