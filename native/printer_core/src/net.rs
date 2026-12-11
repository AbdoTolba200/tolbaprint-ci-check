use serde::Serialize;
use std::io::{ErrorKind, Read, Write};
use std::net::{TcpStream, ToSocketAddrs};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use crate::duplicate_suppression::{duplicate_suppression_for, DuplicateSuppression};

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TcpProbeResult {
    pub ok: bool,
    pub host: String,
    pub port: i32,
    pub timeout_ms: i32,
    pub reachable: bool,
    pub port_open: bool,
    pub latency_ms: i32,
    pub reason: String,
    pub error: String,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TcpSendResult {
    pub ok: bool,
    pub host: String,
    pub port: i32,
    pub timeout_ms: i32,
    pub bytes_sent: i32,
    pub reason: String,
    pub error: String,
    /// Spec 34.21: this sender writes raw bytes, which is what RAW printing over port
    /// 9100 is, and RAW has no duplicate suppression at all: a resent payload prints
    /// again. Always present, never absent, so a caller cannot read silence as safe.
    pub duplicate_suppression: DuplicateSuppression,
    /// Spec 10.4: how far the printer side confirmed this send, stated outright.
    /// "none" = nothing was delivered, "transport-sent" = bytes were written to the
    /// socket (no reply exists in RAW), "transport-accepted" = the LPD daemon acked
    /// every phase, "unknown" = the data was sent but the final ack was lost.
    /// Never "completed": neither protocol can report that a page was printed.
    pub confirmation_level: String,
    /// "failed" | "uncertain" - uncertain means part of the payload reached the wire and the write
    /// then failed, so the printer may act on what it got. RAW has no duplicate suppression, so a
    /// caller must not auto-retry an uncertain send. Same key, same meaning as LpdSendResult's
    /// outcome: the two paths must not disagree about what "the body may have been written" means.
    pub outcome: String,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LpdSendResult {
    pub ok: bool,
    pub host: String,
    pub queue: String,
    pub timeout_ms: i32,
    pub bytes_sent: i32,
    /// Spec 34.21: LPD has no duplicate suppression at all, so a resent job prints
    /// again. Always present, never absent.
    pub duplicate_suppression: DuplicateSuppression,
    /// Spec 10.4: how far the printer side confirmed this send, stated outright.
    /// "none" = nothing was delivered, "transport-sent" = bytes were written to the
    /// socket (no reply exists in RAW), "transport-accepted" = the LPD daemon acked
    /// every phase, "unknown" = the data was sent but the final ack was lost.
    /// Never "completed": neither protocol can report that a page was printed.
    pub confirmation_level: String,
    /// "failed" | "uncertain" — uncertain means the data body reached the wire
    /// but the final LPD ack was lost; callers must not auto-retry.
    pub outcome: String,
    pub reason: String,
    pub error: String,
}

pub fn tcp_probe(host: &str, port: i32, timeout_ms: i32) -> TcpProbeResult {
    let safe_host = host.trim().trim_end_matches('.').to_string();
    let safe_port = port.clamp(1, 65535);
    let safe_timeout = timeout_ms.max(100);
    let mut result = TcpProbeResult {
        ok: false,
        host: safe_host.clone(),
        port: safe_port,
        timeout_ms: safe_timeout,
        reachable: false,
        port_open: false,
        latency_ms: 0,
        reason: String::new(),
        error: String::new(),
    };

    if safe_host.is_empty() {
        result.reason = "Endpoint host is missing.".to_string();
        result.error = result.reason.clone();
        return result;
    }

    let addr = match resolve_socket_addr(&safe_host, safe_port) {
        Ok(addr) => addr,
        Err(error) => {
            result.reason = format!("DNS resolve failed: {error}");
            result.error = result.reason.clone();
            return result;
        }
    };

    let started = Instant::now();
    match TcpStream::connect_timeout(&addr, Duration::from_millis(safe_timeout as u64)) {
        Ok(stream) => {
            result.ok = true;
            result.reachable = true;
            result.port_open = true;
            result.latency_ms = started.elapsed().as_millis().min(i32::MAX as u128) as i32;
            result.reason = format!("Connected to {}:{}", safe_host, safe_port);
            let _ = stream.set_read_timeout(Some(Duration::from_millis(safe_timeout as u64)));
            let _ = stream.set_write_timeout(Some(Duration::from_millis(safe_timeout as u64)));
            result
        }
        Err(error) => {
            result.latency_ms = started.elapsed().as_millis().min(i32::MAX as u128) as i32;
            result.reachable = matches!(error.kind(), ErrorKind::ConnectionRefused);
            result.port_open = false;
            result.reason = if result.reachable {
                format!(
                    "Host {} reachable but port {} is closed/refused.",
                    safe_host, safe_port
                )
            } else {
                format!("TCP probe failed: {error}")
            };
            result.error = error.to_string();
            result
        }
    }
}

/// A write that failed after some bytes reached the wire is uncertain; one that failed before
/// any did is a clean failure. The pair with LPD depends on this line: both paths must answer the
/// same way about what "the body may have been written" means.
fn write_outcome(bytes_written: usize) -> &'static str {
    if bytes_written > 0 {
        "uncertain"
    } else {
        "failed"
    }
}

pub fn tcp_send(host: &str, port: i32, payload: &[u8], timeout_ms: i32) -> TcpSendResult {
    let safe_host = host.trim().trim_end_matches('.').to_string();
    let safe_port = port.clamp(1, 65535);
    let safe_timeout = timeout_ms.max(100);
    let mut result = TcpSendResult {
        ok: false,
        host: safe_host.clone(),
        port: safe_port,
        timeout_ms: safe_timeout,
        bytes_sent: 0,
        reason: String::new(),
        error: String::new(),
        duplicate_suppression: duplicate_suppression_for("raw"),
        confirmation_level: "none".to_string(),
        outcome: "failed".to_string(),
    };

    if safe_host.is_empty() {
        result.reason = "Endpoint host is missing.".to_string();
        result.error = result.reason.clone();
        return result;
    }

    if payload.is_empty() {
        result.reason = "Payload is empty.".to_string();
        result.error = result.reason.clone();
        return result;
    }

    let addr = match resolve_socket_addr(&safe_host, safe_port) {
        Ok(addr) => addr,
        Err(error) => {
            result.reason = format!("DNS resolve failed: {error}");
            result.error = result.reason.clone();
            return result;
        }
    };

    let mut stream =
        match TcpStream::connect_timeout(&addr, Duration::from_millis(safe_timeout as u64)) {
            Ok(stream) => stream,
            Err(error) => {
                result.reason = format!("TCP connect failed: {error}");
                result.error = error.to_string();
                return result;
            }
        };

    let _ = stream.set_read_timeout(Some(Duration::from_millis(safe_timeout as u64)));
    let _ = stream.set_write_timeout(Some(Duration::from_millis(safe_timeout as u64)));

    // A counted loop, not write_all: write_all cannot say how much landed, and a raw send that
    // stopped mid-payload has put part of the document on the wire. Reporting that as a plain
    // failure is the app telling itself nothing was delivered at the moment a retry would print
    // the job twice.
    let mut written: usize = 0;
    while written < payload.len() {
        match stream.write(&payload[written..]) {
            Ok(0) => break,
            Ok(count) => written += count,
            Err(error) => {
                result.bytes_sent = written.min(i32::MAX as usize) as i32;
                result.reason = format!(
                    "TCP write failed after {} of {} bytes: {error}",
                    written,
                    payload.len()
                );
                result.error = error.to_string();
                result.outcome = write_outcome(written).to_string();
                if written > 0 {
                    result.confirmation_level = "unknown".to_string();
                }
                return result;
            }
        }
    }
    if written < payload.len() {
        result.bytes_sent = written.min(i32::MAX as usize) as i32;
        result.reason = format!("TCP write stopped after {} of {} bytes", written, payload.len());
        result.error = result.reason.clone();
        result.outcome = write_outcome(written).to_string();
        if written > 0 {
            result.confirmation_level = "unknown".to_string();
        }
        return result;
    }
    if let Err(error) = stream.flush() {
        // Every byte was written before the flush failed, so the payload is on the wire.
        result.bytes_sent = written.min(i32::MAX as usize) as i32;
        result.reason = format!("TCP flush failed: {error}");
        result.error = error.to_string();
        result.outcome = "uncertain".to_string();
        result.confirmation_level = "unknown".to_string();
        return result;
    }

    result.ok = true;
    result.confirmation_level = "transport-sent".to_string();
    result.bytes_sent = payload.len().min(i32::MAX as usize) as i32;
    result.reason = format!(
        "Sent {} bytes to {}:{}",
        result.bytes_sent, safe_host, safe_port
    );
    result
}

#[cfg(test)]
thread_local! {
    /// Test-only: the TCP port `lpd_send` connects to instead of 515, so a fake server can bind an
    /// unprivileged port. Production always uses 515.
    static TEST_LPD_PORT: std::cell::Cell<Option<u16>> = std::cell::Cell::new(None);
}

/// Test-only: aim `lpd_send` on this thread at `port` (`None` returns it to 515). The fake LPD
/// servers call this from their constructor and clear it when they drop; production never sees it.
#[cfg(test)]
pub fn set_test_lpd_port(port: Option<u16>) {
    TEST_LPD_PORT.with(|slot| slot.set(port));
}

fn lpd_port() -> i32 {
    #[cfg(test)]
    {
        if let Some(port) = TEST_LPD_PORT.with(|slot| slot.get()) {
            return port as i32;
        }
    }
    515
}

pub fn lpd_send(
    host: &str,
    queue: &str,
    job_name: &str,
    payload: &[u8],
    timeout_ms: i32,
) -> LpdSendResult {
    let safe_host = host.trim().trim_end_matches('.').to_string();
    let safe_queue = queue.trim().if_empty("lp").to_string();
    let safe_job_name = {
        let trimmed = job_name.trim();
        if trimmed.is_empty() {
            "TolbaPrint".to_string()
        } else {
            trimmed.chars().take(30).collect()
        }
    };
    let safe_timeout = timeout_ms.max(200);
    let mut result = LpdSendResult {
        ok: false,
        host: safe_host.clone(),
        queue: safe_queue.clone(),
        timeout_ms: safe_timeout,
        bytes_sent: 0,
        // "failed" = definitive; "uncertain" = data body fully written but the
        // final ack was lost — the printer may still print, so never auto-retry.
        outcome: "failed".to_string(),
        reason: String::new(),
        error: String::new(),
        duplicate_suppression: duplicate_suppression_for("lpd"),
        confirmation_level: "none".to_string(),
    };

    if safe_host.is_empty() {
        result.reason = "Endpoint host is missing.".to_string();
        result.error = result.reason.clone();
        return result;
    }

    if payload.is_empty() {
        result.reason = "LPD payload is empty.".to_string();
        result.error = result.reason.clone();
        return result;
    }

    let addr = match resolve_socket_addr(&safe_host, lpd_port()) {
        Ok(addr) => addr,
        Err(error) => {
            result.reason = format!("DNS resolve failed: {error}");
            result.error = result.reason.clone();
            return result;
        }
    };

    let mut stream =
        match TcpStream::connect_timeout(&addr, Duration::from_millis(safe_timeout as u64)) {
            Ok(stream) => stream,
            Err(error) => {
                result.reason = format!("LPD connect failed: {error}");
                result.error = error.to_string();
                return result;
            }
        };
    let _ = stream.set_read_timeout(Some(Duration::from_millis(safe_timeout as u64)));
    let _ = stream.set_write_timeout(Some(Duration::from_millis(safe_timeout as u64)));

    let host_token = "android";
    let job_id = ((SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_else(|_| Duration::from_secs(0))
        .as_millis()
        % 999) as u32)
        .to_string();
    let job_id = format!("{:0>3}", job_id);
    let control_file_name = format!("cfA{}{}", job_id, host_token);
    let data_file_name = format!("dfA{}{}", job_id, host_token);
    let control = format!(
        "H{host}\nPandroid\nJ{job}\nld{data}\nU{data}\nN{job}\n",
        host = host_token,
        job = safe_job_name,
        data = data_file_name
    );
    let control_bytes = control.as_bytes();

    if let Err(error) = send_lpd_receive_job(&mut stream, &safe_queue) {
        result.reason = format!("LPD receive-job command failed: {error}");
        result.error = error;
        return result;
    }

    if let Err(error) =
        send_lpd_control_file(&mut stream, control_file_name.as_str(), control_bytes)
    {
        result.reason = format!("LPD control-file phase failed: {error}");
        result.error = error;
        return result;
    }

    if let Err((error, data_written)) = send_lpd_data_file(&mut stream, data_file_name.as_str(), payload) {
        result.reason = format!("LPD data-file phase failed: {error}");
        result.error = error;
        if data_written {
            result.outcome = "uncertain".to_string();
            result.confirmation_level = "unknown".to_string();
        }
        return result;
    }

    result.ok = true;
    result.confirmation_level = "transport-accepted".to_string();
    result.bytes_sent = payload.len().min(i32::MAX as usize) as i32;
    result.reason = format!(
        "LPD job accepted by {} queue={} bytes={}",
        safe_host, safe_queue, result.bytes_sent
    );
    result
}

fn send_lpd_receive_job(stream: &mut TcpStream, queue: &str) -> Result<(), String> {
    let mut line = Vec::new();
    line.push(0x02u8);
    line.extend_from_slice(queue.as_bytes());
    line.push(b'\n');
    stream
        .write_all(&line)
        .map_err(|e| format!("write receive-job failed: {e}"))?;
    stream
        .flush()
        .map_err(|e| format!("flush receive-job failed: {e}"))?;
    read_lpd_ack(stream)
}

fn send_lpd_control_file(
    stream: &mut TcpStream,
    file_name: &str,
    control: &[u8],
) -> Result<(), String> {
    let header = format!("\u{2}{} {}\n", control.len(), file_name);
    stream
        .write_all(header.as_bytes())
        .map_err(|e| format!("write control header failed: {e}"))?;
    stream
        .flush()
        .map_err(|e| format!("flush control header failed: {e}"))?;
    read_lpd_ack(stream)?;
    stream
        .write_all(control)
        .map_err(|e| format!("write control body failed: {e}"))?;
    stream
        .write_all(&[0u8])
        .map_err(|e| format!("write control trailer failed: {e}"))?;
    stream
        .flush()
        .map_err(|e| format!("flush control body failed: {e}"))?;
    read_lpd_ack(stream)
}

/// Sends the LPD data file. Ok(()) = fully sent and acked. Err((message, data_written))
/// where `data_written` is true when the whole data body+trailer were already flushed
/// and only the final ack failed — the printer may still process the job.
fn send_lpd_data_file(
    stream: &mut TcpStream,
    file_name: &str,
    payload: &[u8],
) -> Result<(), (String, bool)> {
    let header = format!("\u{3}{} {}\n", payload.len(), file_name);
    stream
        .write_all(header.as_bytes())
        .map_err(|e| (format!("write data header failed: {e}"), false))?;
    stream
        .flush()
        .map_err(|e| (format!("flush data header failed: {e}"), false))?;
    read_lpd_ack(stream).map_err(|e| (e, false))?;
    stream
        .write_all(payload)
        .map_err(|e| (format!("write data body failed: {e}"), false))?;
    stream
        .write_all(&[0u8])
        .map_err(|e| (format!("write data trailer failed: {e}"), false))?;
    stream
        .flush()
        .map_err(|e| (format!("flush data body failed: {e}"), false))?;
    read_lpd_ack(stream).map_err(|e| (e, true))
}

fn read_lpd_ack(stream: &mut TcpStream) -> Result<(), String> {
    let mut ack = [0u8; 1];
    stream
        .read_exact(&mut ack)
        .map_err(|e| format!("read ack failed: {e}"))?;
    if ack[0] == 0 {
        Ok(())
    } else {
        Err(format!("server rejected request with ack={}", ack[0]))
    }
}

fn resolve_socket_addr(host: &str, port: i32) -> Result<std::net::SocketAddr, String> {
    let target = format!("{}:{}", host, port.clamp(1, 65535));
    target
        .to_socket_addrs()
        .map_err(|e| e.to_string())?
        .next()
        .ok_or_else(|| "no address resolved".to_string())
}

trait StringExt {
    fn if_empty(self, fallback: &str) -> String;
}

impl StringExt for &str {
    fn if_empty(self, fallback: &str) -> String {
        if self.is_empty() {
            fallback.to_string()
        } else {
            self.to_string()
        }
    }
}

#[cfg(test)]
mod write_outcome_tests {
    use super::write_outcome;

    /// The guard that keeps a send which never wrote a byte from being called uncertain. The
    /// socket tests cannot pin it - a refused connection returns before the write loop - so it is
    /// pinned here, where the decision lives.
    #[test]
    fn write_outcome_depends_on_whether_any_byte_was_written() {
        assert_eq!(write_outcome(0), "failed");
        assert_eq!(write_outcome(1), "uncertain");
        assert_eq!(write_outcome(1024 * 1024), "uncertain");
    }
}
