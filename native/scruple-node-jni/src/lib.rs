use std::fs;
use std::panic;
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use std::thread;
use std::time::{Duration, Instant};

use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jint, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;

use scruple::chain::{ChainConfig, ChainState};
use scruple::p2p::{start_p2p_with_addr, NodeContext, NodeContextConfig, PEERS_FILENAME};
use scruple::params::{Network, NetworkParams};
use scruple::pow::RandomXEngine;
use scruple::rpc::start_rpc_with_addr;

const MIN_PRUNE_KEEP: i32 = 288;

struct RunningNode {
    ctx: Arc<NodeContext>,
    network_name: String,
    rpc_port: u16,
    cookie: String,
}

struct NodeSlot {
    running: Option<RunningNode>,
    last_error: Option<String>,
}

impl NodeSlot {
    const fn new() -> Self {
        Self {
            running: None,
            last_error: None,
        }
    }
}

static ACTIVE_NODE: Mutex<NodeSlot> = Mutex::new(NodeSlot::new());

fn parse_network(raw: &str) -> Result<(Network, &'static str), String> {
    match raw.trim().to_ascii_lowercase().as_str() {
        "mainnet" | "main" => Ok((Network::Mainnet, "mainnet")),
        "testnet" | "test" => Ok((Network::Testnet, "testnet")),
        "devnet" | "dev" => Ok((Network::Devnet, "devnet")),
        other => Err(format!(
            "unsupported network '{other}' (expected mainnet, testnet, or devnet)"
        )),
    }
}

fn stop_active_node_locked(slot: &mut NodeSlot) {
    if let Some(node) = slot.running.take() {
        let ctx = node.ctx;
        ctx.shutdown();
        let weak = Arc::downgrade(&ctx);
        drop(ctx);

        // Wait until detached P2P/RPC loops drop all Arc<NodeContext> clones so
        // TCP sockets and the redb `chain.redb` file lock are 100% released.
        let deadline = Instant::now() + Duration::from_millis(15_000);
        while weak.strong_count() > 0 && Instant::now() < deadline {
            thread::sleep(Duration::from_millis(25));
        }
    }
}

fn start_node_impl(
    network_raw: &str,
    data_dir_raw: &str,
    rpc_port: i32,
    p2p_port: i32,
    prune_blocks: i32,
) -> Result<String, String> {
    let (network, canonical_name) = parse_network(network_raw)?;
    if !(0..=65535).contains(&rpc_port) {
        return Err(format!("invalid rpcPort: {rpc_port}"));
    }
    if !(0..=65535).contains(&p2p_port) {
        return Err(format!("invalid p2pPort: {p2p_port}"));
    }

    let data_dir = PathBuf::from(data_dir_raw);
    fs::create_dir_all(&data_dir)
        .map_err(|e| format!("failed to create node data dir {}: {e}", data_dir.display()))?;

    let mut slot = ACTIVE_NODE
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());

    // Stop any previously running node and wait for full socket + redb lock release.
    stop_active_node_locked(&mut slot);
    slot.last_error = None;

    let params = NetworkParams::for_network(network);
    let prune_keep_blocks = if prune_blocks >= MIN_PRUNE_KEEP as i32 {
        Some(prune_blocks as u64)
    } else {
        None
    };

    let mut pow = RandomXEngine::new();
    let mut chain_opt = None;
    let mut open_err: Option<String> = None;
    for attempt in 0..12 {
        match ChainState::open_with_config(
            params,
            &data_dir,
            ChainConfig {
                prune_keep_blocks,
                txindex: false,
            },
            &mut pow,
        ) {
            Ok(c) => {
                chain_opt = Some(c);
                break;
            }
            Err(e) => {
                let err_str = e.to_string();
                let lower = err_str.to_ascii_lowercase();
                if attempt < 11 && (lower.contains("already open") || lower.contains("lock")) {
                    thread::sleep(Duration::from_millis(300));
                    continue;
                }
                open_err = Some(format!(
                    "failed to open chain state in {}: {err_str}",
                    data_dir.display()
                ));
                break;
            }
        }
    }
    let chain = match chain_opt {
        Some(c) => c,
        None => {
            let msg = open_err.unwrap_or_else(|| "failed to open chain state".to_string());
            slot.last_error = Some(msg.clone());
            return Err(msg);
        }
    };

    let dns_seeds: Vec<String> = params
        .default_dns_seeds
        .iter()
        .map(|s| (*s).to_string())
        .collect();
    let p2p_bind = format!("127.0.0.1:{p2p_port}");
    let rpc_bind = format!("127.0.0.1:{rpc_port}");

    let ctx = NodeContext::new_with_config(
        chain,
        NodeContextConfig {
            listen_addr: p2p_bind,
            initial_peers: Vec::new(),
            external_addr: None,
            dns_seeds,
            peers_file: Some(data_dir.join(PEERS_FILENAME)),
            max_inbound: None,
            no_announce: true,
            seed_mode: false,
        },
    );

    if let Err(e) = start_p2p_with_addr(ctx.clone()) {
        ctx.shutdown();
        let weak = Arc::downgrade(&ctx);
        drop(ctx);
        let deadline = Instant::now() + Duration::from_millis(1_500);
        while weak.strong_count() > 0 && Instant::now() < deadline {
            thread::sleep(Duration::from_millis(20));
        }
        let msg = format!("failed to start P2P listener: {e}");
        slot.last_error = Some(msg.clone());
        return Err(msg);
    }

    let (bound_rpc, cookie) = match start_rpc_with_addr(ctx.clone(), &rpc_bind, &data_dir) {
        Ok(res) => res,
        Err(e) if rpc_port != 0 => match start_rpc_with_addr(ctx.clone(), "127.0.0.1:0", &data_dir) {
            Ok(res) => res,
            Err(e2) => {
                ctx.shutdown();
                let weak = Arc::downgrade(&ctx);
                drop(ctx);
                let deadline = Instant::now() + Duration::from_millis(2_000);
                while weak.strong_count() > 0 && Instant::now() < deadline {
                    thread::sleep(Duration::from_millis(20));
                }
                let msg = format!("failed to start RPC server on {rpc_bind} ({e}) or :0 ({e2})");
                slot.last_error = Some(msg.clone());
                return Err(msg);
            }
        },
        Err(e) => {
            ctx.shutdown();
            let weak = Arc::downgrade(&ctx);
            drop(ctx);
            let deadline = Instant::now() + Duration::from_millis(2_000);
            while weak.strong_count() > 0 && Instant::now() < deadline {
                thread::sleep(Duration::from_millis(20));
            }
            let msg = format!("failed to start RPC server on {rpc_bind}: {e}");
            slot.last_error = Some(msg.clone());
            return Err(msg);
        }
    };

    let bound_rpc_port = bound_rpc.port();
    slot.running = Some(RunningNode {
        ctx,
        network_name: canonical_name.to_string(),
        rpc_port: bound_rpc_port,
        cookie: cookie.clone(),
    });
    slot.last_error = None;

    Ok(cookie)
}

fn throw_runtime_exception(env: &mut JNIEnv, message: &str) {
    let _ = env.throw_new("java/lang/RuntimeException", message);
}

#[no_mangle]
pub extern "system" fn Java_com_scruple_wallet_network_node_EmbeddedNodeNative_nativeStartNode(
    mut env: JNIEnv,
    _class: JClass,
    network: JString,
    data_dir: JString,
    rpc_port: jint,
    p2p_port: jint,
    prune_blocks: jint,
) -> jstring {
    let result = panic::catch_unwind(panic::AssertUnwindSafe(|| -> Result<String, String> {
        let net_str: String = env
            .get_string(&network)
            .map_err(|e| format!("invalid network string: {e}"))?
            .into();
        let dir_str: String = env
            .get_string(&data_dir)
            .map_err(|e| format!("invalid dataDir string: {e}"))?
            .into();
        start_node_impl(&net_str, &dir_str, rpc_port, p2p_port, prune_blocks)
    }));

    match result {
        Ok(Ok(cookie)) => match env.new_string(&cookie) {
            Ok(s) => s.into_raw(),
            Err(e) => {
                throw_runtime_exception(&mut env, &format!("failed to allocate JNI string: {e}"));
                std::ptr::null_mut()
            }
        },
        Ok(Err(err_msg)) => {
            throw_runtime_exception(&mut env, &err_msg);
            std::ptr::null_mut()
        }
        Err(_) => {
            let msg = "native panic while starting embedded Scruple node";
            if let Ok(mut slot) = ACTIVE_NODE.lock() {
                slot.last_error = Some(msg.to_string());
            }
            throw_runtime_exception(&mut env, msg);
            std::ptr::null_mut()
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_scruple_wallet_network_node_EmbeddedNodeNative_nativeStopNode(
    _env: JNIEnv,
    _class: JClass,
) {
    let _ = panic::catch_unwind(panic::AssertUnwindSafe(|| {
        let mut slot = ACTIVE_NODE
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        stop_active_node_locked(&mut slot);
    }));
}

#[no_mangle]
pub extern "system" fn Java_com_scruple_wallet_network_node_EmbeddedNodeNative_nativeIsRunning(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    let running = panic::catch_unwind(panic::AssertUnwindSafe(|| {
        let slot = ACTIVE_NODE
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        slot.running
            .as_ref()
            .map(|n| !n.ctx.is_shutdown())
            .unwrap_or(false)
    }))
    .unwrap_or(false);
    if running {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_com_scruple_wallet_network_node_EmbeddedNodeNative_nativeGetActiveNetwork(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    let res = panic::catch_unwind(panic::AssertUnwindSafe(|| {
        let slot = ACTIVE_NODE
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        slot.running
            .as_ref()
            .filter(|n| !n.ctx.is_shutdown())
            .map(|n| n.network_name.clone())
    }));
    match res {
        Ok(Some(net)) => env
            .new_string(net)
            .map(|s| s.into_raw())
            .unwrap_or(std::ptr::null_mut()),
        _ => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_scruple_wallet_network_node_EmbeddedNodeNative_nativeGetRpcPort(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    panic::catch_unwind(panic::AssertUnwindSafe(|| {
        let slot = ACTIVE_NODE
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        slot.running
            .as_ref()
            .filter(|n| !n.ctx.is_shutdown())
            .map(|n| n.rpc_port as jint)
            .unwrap_or(0)
    }))
    .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_com_scruple_wallet_network_node_EmbeddedNodeNative_nativeGetRpcCookie(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    let res = panic::catch_unwind(panic::AssertUnwindSafe(|| {
        let slot = ACTIVE_NODE
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        slot.running
            .as_ref()
            .filter(|n| !n.ctx.is_shutdown())
            .map(|n| n.cookie.clone())
    }));
    match res {
        Ok(Some(cookie)) => env
            .new_string(cookie)
            .map(|s| s.into_raw())
            .unwrap_or(std::ptr::null_mut()),
        _ => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_scruple_wallet_network_node_EmbeddedNodeNative_nativeGetLastError(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    let res = panic::catch_unwind(panic::AssertUnwindSafe(|| {
        let slot = ACTIVE_NODE
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        slot.last_error.clone()
    }));
    match res {
        Ok(Some(err)) => env
            .new_string(err)
            .map(|s| s.into_raw())
            .unwrap_or(std::ptr::null_mut()),
        _ => std::ptr::null_mut(),
    }
}
