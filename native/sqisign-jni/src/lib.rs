use std::panic;

use jni::objects::{JByteArray, JClass};
use jni::sys::{jboolean, jbyteArray, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use rand_chacha::ChaCha20Rng;
use rand_core::{OsRng, SeedableRng};
use sqisign_rs::{CompressedSignature, Level1, PublicKey, SigningKey};
use zeroize::Zeroize;

const PK_LEN: usize = 83;
const SK_LEN: usize = 270;
const SIG_LEN: usize = 176;
const SEED_LEN: usize = 32;

/// Deterministically derives `(pk[83] || sk[270])` from a 32-byte seed using
/// `ChaCha20Rng::from_seed(seed32)` + `sqisign_rs::generate::<Level1>(&mut rng)`,
/// matching `scruple/src/crypto.rs::generate_keypair_from_seed` bit-for-bit.
#[no_mangle]
pub extern "system" fn Java_com_scruple_wallet_core_crypto_SqisignNative_nativeKeypairFromSeed32(
    env: JNIEnv,
    _class: JClass,
    seed_arr: JByteArray,
) -> jbyteArray {
    let result = panic::catch_unwind(panic::AssertUnwindSafe(|| {
        let mut seed_vec = env.convert_byte_array(&seed_arr).ok()?;
        if seed_vec.len() != SEED_LEN {
            seed_vec.zeroize();
            return None;
        }
        let mut seed = [0u8; SEED_LEN];
        seed.copy_from_slice(&seed_vec);
        seed_vec.zeroize();

        let mut rng = ChaCha20Rng::from_seed(seed);
        seed.zeroize();

        let (pk, sk): (PublicKey<Level1>, SigningKey<Level1>) = sqisign_rs::generate(&mut rng);
        let pk_bytes = pk.to_bytes();
        let mut sk_zero = sk.to_bytes();
        let sk_slice = sk_zero.as_slice();
        if pk_bytes.len() != PK_LEN || sk_slice.len() != SK_LEN {
            return None;
        }

        let mut combined = Vec::with_capacity(PK_LEN + SK_LEN);
        combined.extend_from_slice(pk_bytes.as_slice());
        combined.extend_from_slice(sk_slice);
        sk_zero.zeroize();

        let out = env.byte_array_from_slice(&combined).ok();
        combined.zeroize();
        out.map(|arr| arr.into_raw())
    }));

    match result {
        Ok(Some(raw)) => raw,
        _ => std::ptr::null_mut(),
    }
}

/// Signs `message` with a 270-byte serialized SQIsign Level 1 secret key,
/// returning a 176-byte compressed signature matching `scruple/src/crypto.rs::sign_message`.
#[no_mangle]
pub extern "system" fn Java_com_scruple_wallet_core_crypto_SqisignNative_nativeSign(
    env: JNIEnv,
    _class: JClass,
    sk_arr: JByteArray,
    msg_arr: JByteArray,
) -> jbyteArray {
    let result = panic::catch_unwind(panic::AssertUnwindSafe(|| {
        let mut sk_bytes = env.convert_byte_array(&sk_arr).ok()?;
        if sk_bytes.len() != SK_LEN {
            sk_bytes.zeroize();
            return None;
        }
        let sk_res = SigningKey::<Level1>::from_bytes(&sk_bytes);
        sk_bytes.zeroize();
        let sk = sk_res.ok()?;

        let msg = env.convert_byte_array(&msg_arr).ok()?;
        let mut rng = OsRng;
        let sig = sk.sign(&msg, &mut rng).ok()?;
        let compressed = sig.compress();
        let sig_bytes = compressed.to_bytes();
        if sig_bytes.len() != SIG_LEN {
            return None;
        }

        env.byte_array_from_slice(sig_bytes.as_slice())
            .ok()
            .map(|arr| arr.into_raw())
    }));

    match result {
        Ok(Some(raw)) => raw,
        _ => std::ptr::null_mut(),
    }
}

/// Verifies a 176-byte compressed SQIsign Level 1 signature against an 83-byte public key,
/// matching `scruple/src/crypto.rs::verify_signature`.
#[no_mangle]
pub extern "system" fn Java_com_scruple_wallet_core_crypto_SqisignNative_nativeVerify(
    env: JNIEnv,
    _class: JClass,
    pk_arr: JByteArray,
    msg_arr: JByteArray,
    sig_arr: JByteArray,
) -> jboolean {
    let result = panic::catch_unwind(panic::AssertUnwindSafe(|| -> Option<bool> {
        let pk_bytes = env.convert_byte_array(&pk_arr).ok()?;
        let msg = env.convert_byte_array(&msg_arr).ok()?;
        let sig_bytes = env.convert_byte_array(&sig_arr).ok()?;

        if pk_bytes.len() != PK_LEN || sig_bytes.len() != SIG_LEN {
            return Some(false);
        }

        let pk = match PublicKey::<Level1>::from_bytes(&pk_bytes) {
            Ok(pk) => pk,
            Err(_) => return Some(false),
        };
        let sig = match CompressedSignature::<Level1>::from_bytes(&sig_bytes) {
            Ok(sig) => sig,
            Err(_) => return Some(false),
        };
        Some(pk.verify_compressed(&msg, &sig).is_ok())
    }));

    match result {
        Ok(Some(true)) => JNI_TRUE,
        _ => JNI_FALSE,
    }
}
