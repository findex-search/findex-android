//! The Android app's view of the findex Agent. Every call blocks the calling thread (the app runs
//! them on `WorkManager` or IO threads) and returns a typed error Kotlin can show.

use std::path::{Path, PathBuf};

uniffi::setup_scaffolding!();

/// Why a call failed. `Refused` means retrying won't help (revoked Device, wrong Server key):
/// the app should ask the user to enroll again.
#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum AgentError {
    #[error("{detail}")]
    Refused { detail: String },
    #[error("{detail}")]
    Failed { detail: String },
}

impl From<anyhow::Error> for AgentError {
    fn from(e: anyhow::Error) -> Self {
        let detail = format!("{e:#}");
        if e.downcast_ref::<findex_agent::Fatal>().is_some() {
            Self::Refused { detail }
        } else {
            Self::Failed { detail }
        }
    }
}

fn block_on<T>(f: impl std::future::Future<Output = anyhow::Result<T>>) -> Result<T, AgentError> {
    findex_agent::init_tls();
    let rt = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()
        .map_err(|e| AgentError::Failed {
            detail: e.to_string(),
        })?;
    Ok(rt.block_on(f)?)
}

/// Registers this phone with a one-time Enrollment code from the Server.
///
/// # Errors
/// An invalid code, or a refused or unreachable Server.
#[uniffi::export]
#[allow(
    clippy::needless_pass_by_value,
    reason = "UniFFI passes Kotlin strings as owned values"
)]
pub fn enroll(state_dir: String, code: String) -> Result<(), AgentError> {
    block_on(findex_agent::enroll(Path::new(&state_dir), code.trim()))
}

/// Wakes the sync runs that are going on right now, so they end early.
static STOP: tokio::sync::Notify = tokio::sync::Notify::const_new();

/// Runs a sync until it ends or [`stop_sync`] is called. Stopping drops the connection like a
/// lost network would: the next run catches up from the stored Cursor.
async fn stoppable(sync: impl Future<Output = anyhow::Result<u64>>) -> anyhow::Result<u64> {
    tokio::select! {
        done = sync => done,
        () = STOP.notified() => anyhow::bail!("stopped by the app"),
    }
}

/// Ends the sync runs going on right now (the battery rules no longer allow them). They return
/// an error; a later run continues where they left off.
#[uniffi::export]
pub fn stop_sync() {
    STOP.notify_waiters();
}

fn mode(active: bool) -> findex_agent::Mode {
    if active {
        findex_agent::Mode::Active
    } else {
        findex_agent::Mode::Quiet
    }
}

/// Syncs `root` once and returns the Entry count; the app walks it itself, skipping the
/// `excludes` subtrees. `active` drops the Quiet Mode pacing (the user tapped "sync now").
///
/// # Errors
/// Unreadable state or folder, network failures, refusals.
#[uniffi::export]
#[allow(
    clippy::needless_pass_by_value,
    reason = "UniFFI passes Kotlin values as owned values"
)]
pub fn sync_once(
    state_dir: String,
    root: String,
    active: bool,
    excludes: Vec<String>,
) -> Result<u64, AgentError> {
    let source = findex_agent::Source::Local {
        excludes: excludes.into_iter().map(PathBuf::from).collect(),
    };
    block_on(stoppable(findex_agent::sync(
        Path::new(&state_dir),
        &[PathBuf::from(&root)],
        source,
        mode(active),
        false,
        // One-shot syncs from the app; serving Files and thumbnails isn't offered on Android yet.
        &findex_agent::Serve::default(),
    )))
}

/// Syncs `root` from a walk the scan helper (`libfindex_scan.so`, run as root or as the shell
/// user) writes to the pipe at `pipe_path` (`/proc/self/fd/<n>`), and returns the Entry count.
/// The helper only reads the filesystem; the Device Credential and the network stay here.
///
/// # Errors
/// The helper failed or stopped early, network failures, refusals.
#[uniffi::export]
#[allow(
    clippy::needless_pass_by_value,
    reason = "UniFFI passes Kotlin values as owned values"
)]
pub fn sync_piped(
    state_dir: String,
    root: String,
    active: bool,
    pipe_path: String,
) -> Result<u64, AgentError> {
    let input = std::fs::File::open(&pipe_path).map_err(|e| AgentError::Failed {
        detail: format!("scan helper pipe {pipe_path}: {e}"),
    })?;
    block_on(stoppable(findex_agent::sync(
        Path::new(&state_dir),
        &[PathBuf::from(&root)],
        findex_agent::Source::piped(Box::new(input)),
        mode(active),
        false,
        // One-shot syncs from the app; serving Files and thumbnails isn't offered on Android yet.
        &findex_agent::Serve::default(),
    )))
}

/// Wakes [`stay_online`] so it disconnects.
static OFFLINE: tokio::sync::Notify = tokio::sync::Notify::const_new();
/// Bumped by every [`go_offline`]; a [`stay_online`] that started before ends even when the
/// notification came while it wasn't waiting (connecting, or between attempts).
static OFFLINE_GEN: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);

/// Resolves once [`go_offline`] was called after generation `since`.
async fn offline_since(since: u64) {
    loop {
        let n = OFFLINE.notified();
        tokio::pin!(n);
        n.as_mut().enable();
        if OFFLINE_GEN.load(std::sync::atomic::Ordering::SeqCst) != since {
            return;
        }
        n.await;
    }
}

/// Keeps this phone connected to the Server without syncing, so it shows as online while the
/// app is on screen or after a wake-up push, and, with `serve_files`, serves Transfers and Live
/// Thumbnails below `root`. Blocks until [`go_offline`]; reconnects after network errors.
///
/// # Errors
/// Refusals (revoked Device), unreadable state.
#[uniffi::export]
#[allow(
    clippy::needless_pass_by_value,
    reason = "UniFFI passes Kotlin strings as owned values"
)]
pub fn stay_online(
    state_dir: String,
    roots: Vec<String>,
    serve_files: bool,
    push: Option<String>,
) -> Result<(), AgentError> {
    let since = OFFLINE_GEN.load(std::sync::atomic::Ordering::SeqCst);
    let roots: Vec<PathBuf> = roots.iter().map(PathBuf::from).collect();
    block_on(async {
        // "Let my other devices open files from this phone": Transfers and Live Thumbnails.
        let serve = findex_agent::Serve {
            transfers: serve_files,
            thumbnails: serve_files,
            // Other apps' private folders stay private even when the user syncs them.
            deny: roots
                .iter()
                .flat_map(|r| [r.join("Android/data"), r.join("Android/obb")])
                .collect(),
            ..findex_agent::Serve::default()
        };
        loop {
            let session =
                findex_agent::stay_online(Path::new(&state_dir), &roots, &serve, push.as_deref());
            tokio::select! {
                r = session => {
                    let e = match r {
                        Ok(()) => continue,
                        Err(e) => e,
                    };
                    if e.downcast_ref::<findex_agent::Fatal>().is_some() {
                        return Err(e);
                    }
                }
                () = offline_since(since) => return Ok(()),
            }
            // Network gone: try again shortly, unless the app leaves the screen meanwhile.
            tokio::select! {
                () = tokio::time::sleep(std::time::Duration::from_secs(10)) => {}
                () = offline_since(since) => return Ok(()),
            }
        }
    })
}

/// Ends [`stay_online`] (the app left the screen, or a sync needs the connection).
#[uniffi::export]
pub fn go_offline() {
    OFFLINE_GEN.fetch_add(1, std::sync::atomic::Ordering::SeqCst);
    OFFLINE.notify_waiters();
}

/// Tells the Server this phone is reachable (a short connection, no sync), so it shows as
/// standby between syncs.
///
/// # Errors
/// Refusals, network errors.
#[uniffi::export]
#[allow(
    clippy::needless_pass_by_value,
    reason = "UniFFI passes Kotlin strings as owned values"
)]
pub fn check_in(state_dir: String, push: Option<String>) -> Result<(), AgentError> {
    block_on(findex_agent::check_in(
        Path::new(&state_dir),
        push.as_deref(),
    ))
}
