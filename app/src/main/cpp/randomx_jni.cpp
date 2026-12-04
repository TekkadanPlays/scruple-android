#include <jni.h>
#include <cstdint>
#include <cstring>
#include <new>
#include <vector>

#if defined(__linux__) || defined(__ANDROID__)
#include <sys/mman.h>
#include <unistd.h>
#endif

#include "randomx.h"

namespace {

struct ScrupleRxCache {
    randomx_cache* cache;
    randomx_flags effective_flags;
};

// Fast 1-page probe for W^X-safe JIT (RW -> RX via mprotect, matching RANDOMX_FLAG_SECURE).
bool probeSecureJitSupported() {
#if defined(__linux__) || defined(__ANDROID__)
    long page_size = sysconf(_SC_PAGESIZE);
    if (page_size <= 0) {
        page_size = 4096;
    }
    void* mem = mmap(nullptr, static_cast<size_t>(page_size),
                     PROT_READ | PROT_WRITE,
                     MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (mem == MAP_FAILED) {
        return false;
    }
    int rc = mprotect(mem, static_cast<size_t>(page_size), PROT_READ | PROT_EXEC);
    munmap(mem, static_cast<size_t>(page_size));
    return rc == 0;
#else
    return true;
#endif
}

inline randomx_flags stripJitFlags(randomx_flags flags) {
    return static_cast<randomx_flags>(
        static_cast<int>(flags) & ~(RANDOMX_FLAG_JIT | RANDOMX_FLAG_SECURE)
    );
}

inline randomx_flags sanitizeFlagsForPlatform(randomx_flags flags) {
    int f = static_cast<int>(flags);
#if defined(__ANDROID__)
    // Unprivileged Android apps cannot allocate MAP_HUGETLB pages.
    f &= ~RANDOMX_FLAG_LARGE_PAGES;
#if defined(__aarch64__)
    // On Android ARM64 devices (e.g. Pixel 10 / Tensor G5 / Android 17 with PAC, BTI, TBI,
    // and ART signal-based stack unwinding), RandomX's `jit_compiler_a64_static.S` clobbers
    // x29 (FP) and x30 (LR) with IMUL_RCP literals and lacks BTI landing pads, causing
    // SIGSEGV/SIGABRT crashes inside `app_process64`. Disable dynamic JIT on Android ARM64
    // while keeping RANDOMX_FLAG_HARD_AES (native ARMv8 crypto AES instructions).
    f &= ~(RANDOMX_FLAG_JIT | RANDOMX_FLAG_SECURE);
#else
    // Always enforce W^X-safe JIT (RW <-> RX, never RWX) on Android x86_64/other ABIs.
    if (f & RANDOMX_FLAG_JIT) {
        f |= RANDOMX_FLAG_SECURE;
    }
#endif
#endif
    return static_cast<randomx_flags>(f);
}

} // namespace

extern "C" {

JNIEXPORT jint JNICALL
Java_com_scruple_wallet_miner_pow_RandomXNative_nativeGetRecommendedFlags(
    JNIEnv* /*env*/,
    jclass /*clazz*/
) {
    randomx_flags flags = sanitizeFlagsForPlatform(randomx_get_flags());
    if ((flags & RANDOMX_FLAG_JIT) && !probeSecureJitSupported()) {
        flags = stripJitFlags(flags);
    }
    return static_cast<jint>(flags);
}

JNIEXPORT jlong JNICALL
Java_com_scruple_wallet_miner_pow_RandomXNative_nativeCreateCache(
    JNIEnv* env,
    jclass /*clazz*/,
    jbyteArray keyArr,
    jint flagsInt
) {
    if (keyArr == nullptr) {
        return 0;
    }

    jsize keyLen = env->GetArrayLength(keyArr);
    std::vector<uint8_t> keyBuf(static_cast<size_t>(keyLen));
    if (keyLen > 0) {
        env->GetByteArrayRegion(keyArr, 0, keyLen, reinterpret_cast<jbyte*>(keyBuf.data()));
        if (env->ExceptionCheck()) {
            return 0;
        }
    }

    randomx_flags effective = sanitizeFlagsForPlatform(static_cast<randomx_flags>(flagsInt));
    randomx_cache* cache = randomx_alloc_cache(effective);
    if (cache == nullptr && (effective & RANDOMX_FLAG_JIT)) {
        // Safe W^X fallback to interpreted mode if JIT page allocation was denied.
        effective = stripJitFlags(effective);
        cache = randomx_alloc_cache(effective);
    }
    if (cache == nullptr) {
        return 0;
    }

    randomx_init_cache(cache, keyBuf.empty() ? nullptr : keyBuf.data(), keyBuf.size());

    ScrupleRxCache* wrapper = new (std::nothrow) ScrupleRxCache{cache, effective};
    if (wrapper == nullptr) {
        randomx_release_cache(cache);
        return 0;
    }
    return reinterpret_cast<jlong>(wrapper);
}

JNIEXPORT void JNICALL
Java_com_scruple_wallet_miner_pow_RandomXNative_nativeReleaseCache(
    JNIEnv* /*env*/,
    jclass /*clazz*/,
    jlong cachePtr
) {
    if (cachePtr == 0) {
        return;
    }
    auto* wrapper = reinterpret_cast<ScrupleRxCache*>(cachePtr);
    if (wrapper->cache != nullptr) {
        randomx_release_cache(wrapper->cache);
    }
    delete wrapper;
}

JNIEXPORT jlong JNICALL
Java_com_scruple_wallet_miner_pow_RandomXNative_nativeCreateDataset(
    JNIEnv* /*env*/,
    jclass /*clazz*/,
    jint flagsInt
) {
    randomx_flags flags = sanitizeFlagsForPlatform(static_cast<randomx_flags>(flagsInt));
    // randomx_alloc_dataset only supports RANDOMX_FLAG_LARGE_PAGES (or DEFAULT)
    randomx_flags dsFlags = static_cast<randomx_flags>(
        static_cast<int>(flags) & RANDOMX_FLAG_LARGE_PAGES
    );
    randomx_dataset* dataset = randomx_alloc_dataset(dsFlags);
    return reinterpret_cast<jlong>(dataset);
}

JNIEXPORT void JNICALL
Java_com_scruple_wallet_miner_pow_RandomXNative_nativeInitDataset(
    JNIEnv* /*env*/,
    jclass /*clazz*/,
    jlong datasetPtr,
    jlong cachePtr,
    jlong startItem,
    jlong itemCount
) {
    if (datasetPtr == 0 || cachePtr == 0 || startItem < 0 || itemCount < 0) {
        return;
    }
    auto* dataset = reinterpret_cast<randomx_dataset*>(datasetPtr);
    auto* wrapper = reinterpret_cast<ScrupleRxCache*>(cachePtr);
    if (wrapper->cache == nullptr) {
        return;
    }
    randomx_init_dataset(
        dataset,
        wrapper->cache,
        static_cast<unsigned long>(startItem),
        static_cast<unsigned long>(itemCount)
    );
}

JNIEXPORT jlong JNICALL
Java_com_scruple_wallet_miner_pow_RandomXNative_nativeGetDatasetItemCount(
    JNIEnv* /*env*/,
    jclass /*clazz*/
) {
    return static_cast<jlong>(randomx_dataset_item_count());
}

JNIEXPORT void JNICALL
Java_com_scruple_wallet_miner_pow_RandomXNative_nativeReleaseDataset(
    JNIEnv* /*env*/,
    jclass /*clazz*/,
    jlong datasetPtr
) {
    if (datasetPtr == 0) {
        return;
    }
    auto* dataset = reinterpret_cast<randomx_dataset*>(datasetPtr);
    randomx_release_dataset(dataset);
}

JNIEXPORT jlong JNICALL
Java_com_scruple_wallet_miner_pow_RandomXNative_nativeCreateVm(
    JNIEnv* /*env*/,
    jclass /*clazz*/,
    jint flagsInt,
    jlong cachePtr,
    jlong datasetPtr
) {
    auto* wrapper = (cachePtr != 0) ? reinterpret_cast<ScrupleRxCache*>(cachePtr) : nullptr;
    randomx_cache* rawCache = (wrapper != nullptr) ? wrapper->cache : nullptr;
    auto* rawDataset = (datasetPtr != 0) ? reinterpret_cast<randomx_dataset*>(datasetPtr) : nullptr;

    randomx_flags vmFlags = sanitizeFlagsForPlatform(static_cast<randomx_flags>(flagsInt));

    // In light mode, VM JIT flag must match cache's effective JIT capability.
    if ((vmFlags & RANDOMX_FLAG_JIT) && rawCache != nullptr && !(vmFlags & RANDOMX_FLAG_FULL_MEM)) {
        if (!(wrapper->effective_flags & RANDOMX_FLAG_JIT)) {
            vmFlags = stripJitFlags(vmFlags);
        }
    }

    randomx_vm* vm = randomx_create_vm(vmFlags, rawCache, rawDataset);
    if (vm == nullptr && (vmFlags & RANDOMX_FLAG_JIT)) {
        // Safe W^X fallback to interpreted mode.
        vmFlags = stripJitFlags(vmFlags);
        vm = randomx_create_vm(vmFlags, rawCache, rawDataset);
    }
    return reinterpret_cast<jlong>(vm);
}

JNIEXPORT jbyteArray JNICALL
Java_com_scruple_wallet_miner_pow_RandomXNative_nativeCalculateHash(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong vmPtr,
    jbyteArray inputArr
) {
    if (vmPtr == 0 || inputArr == nullptr) {
        return nullptr;
    }
    auto* vm = reinterpret_cast<randomx_vm*>(vmPtr);

    jsize inputLen = env->GetArrayLength(inputArr);
    std::vector<uint8_t> inputBuf(static_cast<size_t>(inputLen));
    if (inputLen > 0) {
        env->GetByteArrayRegion(inputArr, 0, inputLen, reinterpret_cast<jbyte*>(inputBuf.data()));
        if (env->ExceptionCheck()) {
            return nullptr;
        }
    }

    uint8_t hashOut[RANDOMX_HASH_SIZE];
    randomx_calculate_hash(vm, inputBuf.empty() ? nullptr : inputBuf.data(), inputBuf.size(), hashOut);

    jbyteArray result = env->NewByteArray(RANDOMX_HASH_SIZE);
    if (result == nullptr) {
        return nullptr;
    }
    env->SetByteArrayRegion(result, 0, RANDOMX_HASH_SIZE, reinterpret_cast<const jbyte*>(hashOut));
    return result;
}

JNIEXPORT void JNICALL
Java_com_scruple_wallet_miner_pow_RandomXNative_nativeReleaseVm(
    JNIEnv* /*env*/,
    jclass /*clazz*/,
    jlong vmPtr
) {
    if (vmPtr == 0) {
        return;
    }
    auto* vm = reinterpret_cast<randomx_vm*>(vmPtr);
    randomx_destroy_vm(vm);
}

} // extern "C"
