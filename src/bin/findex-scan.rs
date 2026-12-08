//! The scan helper: `findex-scan <index-root> [--active] [--exclude <path>]…` walks the Index Root
//! and writes it to stdout in the pipe format (`findex_agent::pipe`). The app runs it as root
//! (`su`) or as the shell user (Shizuku) to reach folders it can't read itself. It reads the
//! filesystem only: no Device Credential, no network. Ships in the APK as `libfindex_scan.so` so
//! Android extracts it as an executable.

use std::path::PathBuf;

use anyhow::Context as _;

fn main() -> anyhow::Result<()> {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let root = PathBuf::from(
        args.first()
            .context("usage: findex-scan <index-root> [--active] [--exclude <path>]…")?,
    );
    let mode = if args.iter().any(|a| a == "--active") {
        findex_agent::Mode::Active
    } else {
        findex_agent::Mode::Quiet
    };
    let excludes: Vec<PathBuf> = args
        .windows(2)
        .filter(|w| w[0] == "--exclude")
        .map(|w| PathBuf::from(&w[1]))
        .collect();
    findex_agent::pipe::write_scan(&root, mode, &excludes, std::io::stdout().lock())
}
