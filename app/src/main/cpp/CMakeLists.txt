cmake_minimum_required(VERSION 3.22.1)
project(axiom_llama LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Never let Android Debug builds compile llama.cpp/ggml at -O0
set(CMAKE_BUILD_TYPE Release CACHE STRING "" FORCE)
set(CMAKE_C_FLAGS_DEBUG "-O3 -DNDEBUG -fno-finite-math-only -funroll-loops" CACHE STRING "" FORCE)
set(CMAKE_CXX_FLAGS_DEBUG "-O3 -DNDEBUG -fno-finite-math-only -funroll-loops" CACHE STRING "" FORCE)
set(CMAKE_C_FLAGS_RELEASE "-O3 -DNDEBUG -fno-finite-math-only -funroll-loops" CACHE STRING "" FORCE)
set(CMAKE_CXX_FLAGS_RELEASE "-O3 -DNDEBUG -fno-finite-math-only -funroll-loops" CACHE STRING "" FORCE)

if(ANDROID_ABI STREQUAL "arm64-v8a")
    add_compile_options(-O3 -DNDEBUG -fno-finite-math-only -funroll-loops -march=armv8.2-a+dotprod+fp16)
    set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)
else()
    add_compile_options(-O3 -DNDEBUG -fno-finite-math-only)
endif()

add_library(axiom_llama SHARED llama_jni.cpp)

find_library(log-lib log)

if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp/CMakeLists.txt")
    message(STATUS "Axiom v1.3.0: Building optimized native llama.cpp engine (${ANDROID_ABI})")
    set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
    set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
    set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
    set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)

    add_subdirectory(llama.cpp build-llama EXCLUDE_FROM_ALL)
    target_compile_definitions(axiom_llama PRIVATE AXIOM_HAS_LLAMA=1)
    target_include_directories(axiom_llama PRIVATE
        ${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp/include
        ${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp/ggml/include
    )
    target_link_libraries(axiom_llama PRIVATE llama ${log-lib})
else()
    message(WARNING "Axiom: llama.cpp directory not found; compiling lightweight stub.")
    target_compile_definitions(axiom_llama PRIVATE AXIOM_HAS_LLAMA=0)
    target_link_libraries(axiom_llama PRIVATE ${log-lib})
endif()
