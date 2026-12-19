cmake_minimum_required(VERSION 3.22.1)
project(vaanidub_whisper LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(WHISPER_LOCAL_DIR "${CMAKE_CURRENT_SOURCE_DIR}/third_party/whisper.cpp")

set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(WHISPER_CURL OFF CACHE BOOL "" FORCE)
set(WHISPER_SDL2 OFF CACHE BOOL "" FORCE)
set(WHISPER_ALL_WARNINGS OFF CACHE BOOL "" FORCE)
set(WHISPER_ALL_WARNINGS_3RD_PARTY OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_ALL_WARNINGS OFF CACHE BOOL "" FORCE)

if(EXISTS "${WHISPER_LOCAL_DIR}/CMakeLists.txt")
    message(STATUS "VaaniDub: Using local whisper.cpp at ${WHISPER_LOCAL_DIR}")
    set(WHISPER_SRC_DIR "${WHISPER_LOCAL_DIR}")
    add_subdirectory("${WHISPER_LOCAL_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/whisper_build")
else()
    include(FetchContent)
    message(STATUS "VaaniDub: Fetching whisper.cpp v1.9.6 via FetchContent")
    FetchContent_Declare(
        whisper_cpp
        GIT_REPOSITORY https://github.com/ggml-org/whisper.cpp.git
        GIT_TAG v1.9.6
        GIT_SHALLOW TRUE
    )
    FetchContent_MakeAvailable(whisper_cpp)
    set(WHISPER_SRC_DIR "${whisper_cpp_SOURCE_DIR}")
endif()

add_library(vaanidub_whisper SHARED whisper_jni.cpp)

target_include_directories(vaanidub_whisper PRIVATE
    "${WHISPER_SRC_DIR}/include"
    "${WHISPER_SRC_DIR}/ggml/include"
)

if(ANDROID_ABI STREQUAL "arm64-v8a")
    target_compile_options(vaanidub_whisper PRIVATE -O3)
elseif(ANDROID_ABI STREQUAL "armeabi-v7a")
    target_compile_options(vaanidub_whisper PRIVATE -O3 -mfpu=neon-vfpv4)
else()
    target_compile_options(vaanidub_whisper PRIVATE -O3)
endif()

find_library(LOG_LIB log)
find_library(ANDROID_LIB android)

target_link_libraries(vaanidub_whisper PRIVATE
    whisper
    ${LOG_LIB}
    ${ANDROID_LIB}
)
