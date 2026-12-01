//! Small CLI around the IPP simulator fixture: `cargo run --example ipp_sim -- --scenario ok`.
//!
//! Prints the bound port on the first line so a shell test can point the app at it.

#[path = "../tests/support/ipp_sim.rs"]
mod ipp_sim;

use ipp_sim::{Scenario, SimConfig};

fn main() {
    let mut scenario = Scenario::Ok;
    let mut port: u16 = 0;
    let mut log: Option<std::path::PathBuf> = None;

    let mut args = std::env::args().skip(1);
    while let Some(arg) = args.next() {
        match arg.as_str() {
            "--scenario" => {
                let name = args.next().unwrap_or_default();
                scenario = Scenario::parse(&name).unwrap_or_else(|| {
                    eprintln!(
                        "unknown scenario '{name}'. Use one of: ok, wrong-paper, tray-not-ready, unsupported-format, drop-mid-job, auth-401"
                    );
                    std::process::exit(2);
                });
            }
            "--port" => {
                port = args.next().and_then(|value| value.parse().ok()).unwrap_or(0);
            }
            "--log" => {
                log = args.next().map(std::path::PathBuf::from);
            }
            "--help" | "-h" => {
                println!("usage: ipp_sim --scenario <name> [--port N] [--log PATH]");
                return;
            }
            other => {
                eprintln!("unknown argument '{other}'");
                std::process::exit(2);
            }
        }
    }

    match ipp_sim::start(SimConfig { scenario, port, log_path: log }) {
        Ok(running) => {
            println!("{}", running.port);
            // Keep the process alive; the OS closes the listener when the process exits.
            loop {
                std::thread::sleep(std::time::Duration::from_secs(3600));
            }
        }
        Err(error) => {
            eprintln!("failed to start simulator: {error}");
            std::process::exit(1);
        }
    }
}
