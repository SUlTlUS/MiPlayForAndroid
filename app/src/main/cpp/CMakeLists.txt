cmake_minimum_required(VERSION 3.22.1)
project(miplay_jni C)

add_library(miplay_core SHARED IMPORTED)
set_target_properties(miplay_core PROPERTIES
    IMPORTED_LOCATION "${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}/libmiplay_core.so"
)

add_library(miplay_jni SHARED miplay_jni.c)

target_link_libraries(miplay_jni
    miplay_core
    log
)
