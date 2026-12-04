cmake_minimum_required(VERSION 3.22.1)
project(scruple_randomx LANGUAGES C CXX ASM)

include(CheckCXXCompilerFlag)
include(CheckCCompilerFlag)
include(CheckIncludeFile)

set(RANDOMX_DIR "${CMAKE_CURRENT_SOURCE_DIR}/randomx")

set(RANDOMX_SOURCES
    ${RANDOMX_DIR}/src/aes_hash.cpp
    ${RANDOMX_DIR}/src/allocator.cpp
    ${RANDOMX_DIR}/src/argon2_avx2.c
    ${RANDOMX_DIR}/src/argon2_core.c
    ${RANDOMX_DIR}/src/argon2_ref.c
    ${RANDOMX_DIR}/src/argon2_ssse3.c
    ${RANDOMX_DIR}/src/assembly_generator_x86.cpp
    ${RANDOMX_DIR}/src/blake2/blake2b.c
    ${RANDOMX_DIR}/src/blake2_generator.cpp
    ${RANDOMX_DIR}/src/bytecode_machine.cpp
    ${RANDOMX_DIR}/src/cpu.cpp
    ${RANDOMX_DIR}/src/dataset.cpp
    ${RANDOMX_DIR}/src/instruction.cpp
    ${RANDOMX_DIR}/src/instructions_portable.cpp
    ${RANDOMX_DIR}/src/randomx.cpp
    ${RANDOMX_DIR}/src/reciprocal.c
    ${RANDOMX_DIR}/src/soft_aes.cpp
    ${RANDOMX_DIR}/src/superscalar.cpp
    ${RANDOMX_DIR}/src/virtual_machine.cpp
    ${RANDOMX_DIR}/src/virtual_memory.c
    ${RANDOMX_DIR}/src/vm_compiled.cpp
    ${RANDOMX_DIR}/src/vm_compiled_light.cpp
    ${RANDOMX_DIR}/src/vm_interpreted.cpp
    ${RANDOMX_DIR}/src/vm_interpreted_light.cpp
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
    list(APPEND RANDOMX_SOURCES
        ${RANDOMX_DIR}/src/jit_compiler_x86.cpp
        ${RANDOMX_DIR}/src/jit_compiler_x86_static.S
    )

    check_cxx_compiler_flag(-maes HAVE_MAES)
    if(HAVE_MAES)
        list(APPEND RANDOMX_EXTRA_FLAGS -maes)
    endif()
    check_c_compiler_flag(-mssse3 HAVE_SSSE3)
    if(HAVE_SSSE3)
        set_source_files_properties(${RANDOMX_DIR}/src/argon2_ssse3.c PROPERTIES COMPILE_FLAGS "-mssse3")
    endif()
    check_c_compiler_flag(-mavx2 HAVE_AVX2)
    if(HAVE_AVX2)
        set_source_files_properties(${RANDOMX_DIR}/src/argon2_avx2.c PROPERTIES COMPILE_FLAGS "-mavx2")
    endif()
elseif(ARCH_ID STREQUAL "aarch64" OR ARCH_ID STREQUAL "arm64" OR ARCH_ID STREQUAL "armv8-a")
    list(APPEND RANDOMX_SOURCES
        ${RANDOMX_DIR}/src/jit_compiler_a64.cpp
        ${RANDOMX_DIR}/src/jit_compiler_a64_static.S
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

add_library(randomx STATIC ${RANDOMX_SOURCES})
set_target_properties(randomx PROPERTIES
    POSITION_INDEPENDENT_CODE ON
    CXX_STANDARD 11
    CXX_STANDARD_REQUIRED ON
)
target_include_directories(randomx PUBLIC "${RANDOMX_DIR}/src")
# Always optimize RandomX hot loops even in debug APK builds
target_compile_options(randomx PRIVATE -O3 ${RANDOMX_EXTRA_FLAGS})

add_library(scruple_randomx SHARED randomx_jni.cpp)
set_target_properties(scruple_randomx PROPERTIES
    CXX_STANDARD 17
    CXX_STANDARD_REQUIRED ON
)
target_compile_options(scruple_randomx PRIVATE -O3 -fvisibility=hidden)
target_link_libraries(scruple_randomx PRIVATE randomx)

if(ANDROID)
    # 16 KB ELF page alignment for Android 15+ devices
    target_link_options(scruple_randomx PRIVATE -Wl,-z,max-page-size=16384)
else()
    # Host Linux JVM build for `./gradlew testDebugUnitTest`
    if(DEFINED ENV{JAVA_HOME})
        set(JNI_INCLUDE_DIRS
            "$ENV{JAVA_HOME}/include"
            "$ENV{JAVA_HOME}/include/linux"
        )
    else()
        find_package(JNI REQUIRED)
    endif()
    target_include_directories(scruple_randomx PRIVATE ${JNI_INCLUDE_DIRS})
endif()
