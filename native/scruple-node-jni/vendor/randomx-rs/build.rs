use std::env;
use std::path::PathBuf;

use cmake::Config;

fn main() {
    let target_os = env::var("CARGO_CFG_TARGET_OS").unwrap_or_else(|_| "linux".to_string());
    let target_arch = env::var("CARGO_CFG_TARGET_ARCH").unwrap_or_default();
    let randomx_dir = env::var("RANDOMX_DIR").unwrap_or_else(|_| "RandomX".to_string());

    let mut cfg = Config::new(&randomx_dir);
    cfg.profile("Release");

    if target_os == "android" {
        let ndk = env::var("ANDROID_NDK_HOME")
            .or_else(|_| env::var("NDK_HOME"))
            .unwrap_or_else(|_| "/home/barry/Android/Sdk/ndk/27.0.12077973".to_string());
        let toolchain = PathBuf::from(&ndk)
            .join("build")
            .join("cmake")
            .join("android.toolchain.cmake");
        let (android_abi, sysroot_triple) = match target_arch.as_str() {
            "aarch64" => ("arm64-v8a", "aarch64-linux-android"),
            "arm" => ("armeabi-v7a", "arm-linux-androideabi"),
            "x86_64" => ("x86_64", "x86_64-linux-android"),
            "x86" => ("x86", "i686-linux-android"),
            other => panic!("Unsupported Android target arch for RandomX: {}", other),
        };

        cfg.define("CMAKE_TOOLCHAIN_FILE", toolchain)
            .define("ANDROID_ABI", android_abi)
            .define("ANDROID_PLATFORM", "android-26")
            .define("ANDROID_STL", "c++_static")
            .define("ARCH", "default");

        let randomx_path = cfg.build();
        println!(
            "cargo:rustc-link-search=native={}/lib64",
            randomx_path.display()
        );
        println!(
            "cargo:rustc-link-search=native={}/lib",
            randomx_path.display()
        );
        println!("cargo:rustc-link-lib=static=randomx");

        let sysroot_lib = PathBuf::from(&ndk)
            .join("toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib")
            .join(sysroot_triple);
        // Put API 26 versioned libc.so directory first so 32-bit armeabi-v7a resolves LIBC_N symbols
        println!(
            "cargo:rustc-link-search=native={}",
            sysroot_lib.join("26").display()
        );
        println!("cargo:rustc-link-search=native={}", sysroot_lib.display());
        println!("cargo:rustc-link-lib=static=c++_static");
        println!("cargo:rustc-link-lib=static=c++abi");

        // Link NDK clang_rt builtins (provides `__clear_cache` required by RandomX AArch64 JIT
        // because Rust invokes the linker with `-nodefaultlibs`).
        let rt_arch = match target_arch.as_str() {
            "aarch64" => "aarch64",
            "arm" => "arm",
            "x86_64" => "x86_64",
            "x86" => "i686",
            other => panic!("Unsupported Android target arch for clang_rt: {}", other),
        };
        let clang_lib_root = PathBuf::from(&ndk)
            .join("toolchains/llvm/prebuilt/linux-x86_64/lib/clang");
        if let Ok(entries) = std::fs::read_dir(&clang_lib_root) {
            for entry in entries.flatten() {
                let linux_dir = entry.path().join("lib/linux");
                let rt_file = linux_dir.join(format!("libclang_rt.builtins-{}-android.a", rt_arch));
                if rt_file.exists() {
                    println!("cargo:rustc-link-search=native={}", linux_dir.display());
                    println!(
                        "cargo:rustc-link-lib=static=clang_rt.builtins-{}-android",
                        rt_arch
                    );
                    break;
                }
            }
        }
    } else {
        cfg.define("ARCH", "default");
        let randomx_path = cfg.build();
        println!(
            "cargo:rustc-link-search=native={}/lib64",
            randomx_path.display()
        );
        println!(
            "cargo:rustc-link-search=native={}/lib",
            randomx_path.display()
        );
        println!("cargo:rustc-link-lib=static=randomx");

        let dylib_name = match target_os.as_str() {
            "freebsd" | "macos" | "ios" => "c++",
            "windows" => "msvcrt",
            _ => "stdc++",
        };
        println!("cargo:rustc-link-lib=dylib={}", dylib_name);

        if cfg!(target_os = "windows") {
            println!("cargo:rustc-link-lib=advapi32");
        }
    }
}
