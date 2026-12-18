cmake_minimum_required(VERSION 3.22.1)
project(voxruntime LANGUAGES CXX)

add_library(voxruntime SHARED vox_runtime.cpp)
target_compile_features(voxruntime PRIVATE cxx_std_17)
