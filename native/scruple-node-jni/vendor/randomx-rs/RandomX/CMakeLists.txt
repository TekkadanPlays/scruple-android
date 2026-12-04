cmake_minimum_required(VERSION 3.18)
project(RandomX LANGUAGES C CXX ASM)

include(CheckCXXCompilerFlag)
include(CheckCCompilerFlag)
include(CheckIncludeFile)

set(randomx_sources
    src/aes_hash.cpp
    src/allocator.cpp
    src/argon2_avx2.c
    src/argon2_core.c
    src/argon2_ref.c
    src/argon2_ssse3.c
    src/assembly_generator_x86.cpp
    src/blake2/blake2b.c
    src/blake2_generator.cpp
    src/bytecode_machine.cpp
    src/cpu.cpp
    src/dataset.cpp
    src/instruction.cpp
    src/instructions_portable.cpp
    src/randomx.cpp
    src/reciprocal.c
    src/soft_aes.cpp
    src/superscalar.cpp
    src/virtual_machine.cpp
    src/virtual_memory.c
    src/vm_compiled.cpp
    src/vm_compiled_light.cpp
    src/vm_interpreted.cpp
    src/vm_interpreted_light.cpp
)

string(TOLOWER "${CMAKE_SYSTEM_PROCESSOR}" ARCH_ID)
if(ANDROID)
    if(ANDROID_ABI STREQUAL "arm64-v8a")
        set(ARCH_ID "aarch64")
    elseif(ANDROID_ABI STREQUAL "x86_64")
        set(ARCH_ID "x86_64")
    elseif(ANDROID_ABI STREQUAL "armeabi-v7a")
        set(ARCH_ID "armv7-a")
    elseif(ANDROID_ABI STREQUAL "x86")
        set(ARCH_ID "x86")
    endif()
endif()

set(RANDOMX_EXTRA_FLAGS "")

if((CMAKE_SIZEOF_VOID_P EQUAL 8) AND (ARCH_ID STREQUAL "x86_64" OR ARCH_ID STREQUAL "x86-64" OR ARCH_ID STREQUAL "amd64"))
    list(APPEND randomx_sources
        src/jit_compiler_x86.cpp
        src/jit_compiler_x86_static.S
    )
    check_cxx_compiler_flag(-maes HAVE_MAES)
    if(HAVE_MAES)
        list(APPEND RANDOMX_EXTRA_FLAGS -maes)
    endif()
    check_c_compiler_flag(-mssse3 HAVE_SSSE3)
    if(HAVE_SSSE3)
        set_source_files_properties(src/argon2_ssse3.c PROPERTIES COMPILE_FLAGS "-mssse3")
    endif()
    check_c_compiler_flag(-mavx2 HAVE_AVX2)
    if(HAVE_AVX2)
        set_source_files_properties(src/argon2_avx2.c PROPERTIES COMPILE_FLAGS "-mavx2")
    endif()
elseif(ARCH_ID STREQUAL "aarch64" OR ARCH_ID STREQUAL "arm64" OR ARCH_ID STREQUAL "armv8-a")
    list(APPEND randomx_sources
        src/jit_compiler_a64.cpp
        src/jit_compiler_a64_static.S
    )
    check_include_file(asm/hwcap.h HAVE_HWCAP)
    if(HAVE_HWCAP)
        add_definitions(-DHAVE_HWCAP)
    endif()
    check_cxx_compiler_flag(-march=armv8-a+crypto HAVE_ARMV8_CRYPTO)
    if(HAVE_ARMV8_CRYPTO)
        list(APPEND RANDOMX_EXTRA_FLAGS -march=armv8-a+crypto)
    endif()
endif()

add_library(randomx STATIC ${randomx_sources})
set_target_properties(randomx PROPERTIES
    POSITION_INDEPENDENT_CODE ON
    CXX_STANDARD 11
    CXX_STANDARD_REQUIRED ON
    PUBLIC_HEADER src/randomx.h
)
target_include_directories(randomx PUBLIC "${CMAKE_CURRENT_SOURCE_DIR}/src")
target_compile_options(randomx PRIVATE -O3 ${RANDOMX_EXTRA_FLAGS})

include(GNUInstallDirs)
install(TARGETS randomx
    ARCHIVE DESTINATION ${CMAKE_INSTALL_LIBDIR}
    LIBRARY DESTINATION ${CMAKE_INSTALL_LIBDIR}
    PUBLIC_HEADER DESTINATION ${CMAKE_INSTALL_INCLUDEDIR}
)
