cmake_minimum_required(VERSION 3.22.1)
project(voxruntime LANGUAGES CXX)

if(NOT VOX_LLAMA_ROOT)
    message(FATAL_ERROR "VOX_LLAMA_ROOT is not set. Run scripts/build-llama-android.sh before assembling.")
endif()

set(VOX_REQUIRED_LIBS
    libllama.a
    libmtmd.a
    libggml.a
    libggml-base.a
    libggml-cpu.a
    libggml-opencl.a
    libOpenCL.a
    libvendor-wuffs.a
    libvendor-hash.a
)
set(VOX_LLAMA_LIBS "")
foreach(name ${VOX_REQUIRED_LIBS})
    set(path "${VOX_LLAMA_ROOT}/lib/${name}")
    if(NOT EXISTS "${path}")
        message(FATAL_ERROR "Missing ${path}. Run scripts/build-llama-android.sh.")
    endif()
    list(APPEND VOX_LLAMA_LIBS "${path}")
endforeach()

add_library(voxruntime SHARED vox_runtime.cpp)
target_compile_features(voxruntime PRIVATE cxx_std_17)
target_include_directories(voxruntime PRIVATE
    "${VOX_LLAMA_ROOT}/include"
    "${VOX_LLAMA_ROOT}/include/mtmd"
)
target_compile_definitions(voxruntime PRIVATE VOX_OPENCL_BUILT=1 VOX_HEXAGON_BUILT=0)
target_compile_options(voxruntime PRIVATE -O3 -fvisibility=hidden)
target_link_options(voxruntime PRIVATE "-Wl,-z,max-page-size=16384")
target_link_libraries(voxruntime
    -Wl,--whole-archive
    ${VOX_LLAMA_LIBS}
    -Wl,--no-whole-archive
    android
    log
    dl
    m
    atomic
)
