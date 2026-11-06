use serde::Serialize;
use std::io::{Read, Write};
use std::net::{TcpStream, ToSocketAddrs};
use std::time::Duration;

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PjlProbeResult {
    pub ok: bool,
    pub classification: String,
    pub reason: String,
    pub trace_request_id: String,
    pub host: String,
    pub port: i32,
    pub identity: String,
    pub status_lines: Vec<String>,
    pub raw_response: String,
    pub error: String,
}

pub fn probe(host: &str, port: i32, timeout_ms: i32, trace_id: &str) -> PjlProbeResult {
    let host_clean = host.trim().to_string();
    if host_clean.is_empty() {
        return PjlProbeResult {
            ok: false,
            classification: "Unsupported".to_string(),
            reason: "PJL probe requires a host.".to_string(),
            trace_request_id: trace_id.to_string(),
            host: host_clean,
            port,
            identity: String::new(),
            status_lines: vec![],
            raw_response: String::new(),
            error: "missing_host".to_string(),
        };
    }

    let p = if port > 0 { port as u16 } else { 9100 };
    let timeout = Duration::from_millis(timeout_ms.max(900) as u64);

    let addr_text = format!("{}:{}", host_clean, p);
    let addrs: Vec<_> = match addr_text.to_socket_addrs() {
        Ok(v) => v.collect(),
        Err(err) => {
            return PjlProbeResult {
                ok: false,
                classification: "Limited".to_string(),
                reason: format!("PJL resolve failed: {}", err),
                trace_request_id: trace_id.to_string(),
                host: host_clean,
                port: p as i32,
                identity: String::new(),
                status_lines: vec![],
                raw_response: String::new(),
                error: err.to_string(),
            }
        }
    };
    if addrs.is_empty() {
        return PjlProbeResult {
            ok: false,
            classification: "Limited".to_string(),
            reason: "PJL resolve failed: no address".to_string(),
            trace_request_id: trace_id.to_string(),
            host: host_clean,
            port: p as i32,
            identity: String::new(),
            status_lines: vec![],
            raw_response: String::new(),
            error: "no_address".to_string(),
        };
    }

    let mut stream = None;
    let mut last_error = String::new();
    for addr in addrs {
        match TcpStream::connect_timeout(&addr, timeout) {
            Ok(s) => {
                stream = Some(s);
                break;
            }
            Err(err) => {
                last_error = err.to_string();
            }
        }
    }
    let mut socket = match stream {
        Some(s) => s,
        None => {
            return PjlProbeResult {
                ok: false,
                classification: "Limited".to_string(),
                reason: format!("PJL connect failed: {}", last_error),
                trace_request_id: trace_id.to_string(),
                host: host_clean,
                port: p as i32,
                identity: String::new(),
                status_lines: vec![],
                raw_response: String::new(),
                error: last_error,
            };
        }
    };

    let _ = socket.set_read_timeout(Some(timeout));
    let _ = socket.set_write_timeout(Some(timeout));

    let query = b"\x1B%-12345X@PJL INFO ID\r\n@PJL INFO STATUS\r\n@PJL INFO CONFIG\r\n\x1B%-12345X";
    if let Err(err) = socket.write_all(query) {
        return PjlProbeResult {
            ok: false,
            classification: "Limited".to_string(),
            reason: format!("PJL write failed: {}", err),
            trace_request_id: trace_id.to_string(),
            host: host_clean,
            port: p as i32,
            identity: String::new(),
            status_lines: vec![],
            raw_response: String::new(),
            error: err.to_string(),
        };
    }
    let _ = socket.flush();

    let mut buffer = vec![0u8; 8192];
    let size = match socket.read(&mut buffer) {
        Ok(n) => n,
        Err(err) => {
            return PjlProbeResult {
                ok: false,
                classification: "ReachableButUnconfirmed".to_string(),
                reason: format!("PJL read failed: {}", err),
                trace_request_id: trace_id.to_string(),
                host: host_clean,
                port: p as i32,
                identity: String::new(),
                status_lines: vec![],
                raw_response: String::new(),
                error: err.to_string(),
            };
        }
    };

    let raw = String::from_utf8_lossy(&buffer[..size]).replace('\u{0}', "");
    let mut lines: Vec<String> = raw
        .lines()
        .map(|line| line.trim())
        .filter(|line| !line.is_empty())
        .map(|line| line.to_string())
        .collect();

    if lines.len() > 40 {
        lines.truncate(40);
    }

    let identity = lines
        .iter()
        .find(|line| line.to_ascii_uppercase().contains("ID"))
        .cloned()
        .or_else(|| lines.first().cloned())
        .unwrap_or_default();

    let has_pjl_mark = raw.to_ascii_uppercase().contains("@PJL") || !identity.is_empty();
    let (ok, classification, reason, error) = if has_pjl_mark {
        (
            true,
            "Reachable".to_string(),
            "PJL identity/status query succeeded.".to_string(),
            String::new(),
        )
    } else {
        (
            false,
            "ReachableButUnconfirmed".to_string(),
            "Device answered on raw port but did not expose PJL status text.".to_string(),
            String::new(),
        )
    };

    PjlProbeResult {
        ok,
        classification,
        reason,
        trace_request_id: trace_id.to_string(),
        host: host_clean,
        port: p as i32,
        identity,
        status_lines: lines,
        raw_response: raw,
        error,
    }
}
