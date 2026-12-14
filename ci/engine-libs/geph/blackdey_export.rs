// Blackdey engine C ABI for geph5-client (docs/engine-download.md). Added to the pinned
// geph5-client crate by ci/build-engine-libs.sh, which already builds a cdylib, so the in-app
// library runs exactly what the geph5-client binary's main() runs: read the YAML/JSON config
// named by --config, start the client, block until it dies.
//
//   int  blackdey_start(int argc, char** argv);   argv[0] = library path; returns the exit code
//   void blackdey_stop(void);                     ends the engine (SIGTERM to the host process)

use std::ffi::{CStr, c_char, c_int};
use std::path::PathBuf;

fn run(args: Vec<String>) -> anyhow::Result<()> {
    let mut config: Option<PathBuf> = None;
    let mut vpn_fd: Option<i32> = None;
    let mut it = args.into_iter().skip(1);
    while let Some(a) = it.next() {
        if a == "--config" || a == "-c" {
            config = it.next().map(PathBuf::from);
        } else if let Some(v) = a.strip_prefix("--config=") {
            config = Some(PathBuf::from(v));
        } else if a == "--vpn-fd" {
            vpn_fd = it.next().and_then(|v| v.parse().ok());
        } else if let Some(v) = a.strip_prefix("--vpn-fd=") {
            vpn_fd = v.parse().ok();
        } else {
            anyhow::bail!("unsupported argument: {a}");
        }
    }
    let path = config.ok_or_else(|| anyhow::anyhow!("--config is required"))?;
    let value: serde_json::Value = serde_yaml::from_slice(&std::fs::read(path)?)?;
    let config: crate::Config = serde_json::from_value(value)?;
    let client = crate::Client::start_with_vpn_fd(config, vpn_fd);
    geph5_rt::block_on(client.wait_until_dead())?;
    Ok(())
}

#[unsafe(no_mangle)]
pub unsafe extern "C" fn blackdey_start(argc: c_int, argv: *const *const c_char) -> c_int {
    let mut args = Vec::new();
    if !argv.is_null() {
        for i in 0..argc.max(0) as isize {
            let p = unsafe { *argv.offset(i) };
            if p.is_null() {
                break;
            }
            args.push(unsafe { CStr::from_ptr(p) }.to_string_lossy().into_owned());
        }
    }
    match run(args) {
        Ok(()) => 0,
        Err(e) => {
            eprintln!("Error: {e:?}");
            1
        }
    }
}

#[unsafe(no_mangle)]
pub extern "C" fn blackdey_stop() {
    unsafe {
        libc::kill(libc::getpid(), libc::SIGTERM);
    }
}
