use serde::Serialize;
use std::io::{ErrorKind, Read, Write};
use std::net::{IpAddr, SocketAddr, TcpStream, ToSocketAddrs};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use crate::duplicate_suppression::{duplicate_suppression_for, DuplicateSuppression};
use socket2::{Domain, Protocol, Socket, Type};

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
    /// 51.2a: what this connect said, in the five names `ConnectState` owns - "open", "refused",
    /// "timedOut", "unreachable", "couldNotSend". The reply carried `reachable` and `port_open`,
    /// two booleans, so every caller that needed to tell a refusal from a timeout had to guess it
    /// from `reason` text or lose it. Nothing is derived from this field: it is the answer.
    pub state: String,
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

/// A TCP connect that leaves by a named local address.
///
/// `local_address` is an `Option` and not a string: `None` means this caller has no interface fact
/// for the host, and the connection is made exactly as it was before interfaces were named. An empty
/// string would be a value pretending to be a fact, and there is no address called "".
pub fn tcp_probe(host: &str, port: i32, timeout_ms: i32) -> TcpProbeResult {
    tcp_probe_from(host, port, timeout_ms, None)
}

/// The same probe, leaving by `local_address` when one is named. A bind that fails is reported as a
/// probe that did not run, never as a closed port: "we could not ask" and "the answer is no" are
/// different answers, and a caller that reads the second when it was given the first will believe it.
pub fn tcp_probe_from(
    host: &str,
    port: i32,
    timeout_ms: i32,
    local_address: Option<IpAddr>,
) -> TcpProbeResult {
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
        // Nothing has been sent yet, so the honest state is the phone's, not the printer's.
        state: ConnectState::CouldNotSend.as_str().to_string(),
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
    let attempt = connect_tcp_from(addr, safe_timeout, local_address);
    if let (Some(local), Err(error)) = (local_address, &attempt) {
        if error.kind() == ErrorKind::AddrNotAvailable {
            result.ok = false;
            result.reachable = false;
            result.port_open = false;
            result.latency_ms = started.elapsed().as_millis().min(i32::MAX as u128) as i32;
            result.reason = format!("Could not leave by {local}, so the probe did not run: {error}");
            result.error = "BIND_FAILED".to_string();
            result.state = ConnectState::CouldNotSend.as_str().to_string();
            return result;
        }
    }
    match attempt {
        Ok(stream) => {
            result.ok = true;
            result.reachable = true;
            result.port_open = true;
            result.latency_ms = started.elapsed().as_millis().min(i32::MAX as u128) as i32;
            result.state = ConnectState::Open.as_str().to_string();
            result.reason = format!("Connected to {}:{}", safe_host, safe_port);
            let _ = stream.set_read_timeout(Some(Duration::from_millis(safe_timeout as u64)));
            let _ = stream.set_write_timeout(Some(Duration::from_millis(safe_timeout as u64)));
            result
        }
        Err(error) => {
            result.latency_ms = started.elapsed().as_millis().min(i32::MAX as u128) as i32;
            result.reachable = matches!(error.kind(), ErrorKind::ConnectionRefused);
            result.port_open = false;
            result.state = connect_state_of(&error).as_str().to_string();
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

/// 50.13: the send every existing caller uses, with no cancellation channel. Kept as its own name so the JNI
/// export and every Rust caller stay untouched.
pub fn tcp_send(host: &str, port: i32, payload: &[u8], timeout_ms: i32) -> TcpSendResult {
    tcp_send_with_cancel(host, port, payload, timeout_ms, None)
}

/// 50.13: the same send, asking `cancel` before every socket write.
///
/// Why a flag and not a callback: a callback would be a JNI upcall per write, and at this granularity that is
/// thousands of transitions for one job - cost added to the hot path to make cancellation observable. A relaxed
/// atomic load between writes is nearly free, and it is enough, because the question is only "was a cancel
/// accepted since the last write".
///
/// The answer is the same shape as every other early stop here: `bytes_sent` says how much landed, and the
/// outcome comes from [write_outcome], so a cancel after the first byte is "uncertain" rather than "failed" -
/// part of the document is on the wire and a retry could print it twice.
pub fn tcp_send_with_cancel(
    host: &str,
    port: i32,
    payload: &[u8],
    timeout_ms: i32,
    cancel: Option<&std::sync::atomic::AtomicBool>,
) -> TcpSendResult {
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

    // 50.13: how much of the payload one write call is allowed to take. See the loop below for why.
    const TCP_SEND_CHUNK: usize = 64 * 1024;

    // A counted loop, not write_all: write_all cannot say how much landed, and a raw send that
    // stopped mid-payload has put part of the document on the wire. Reporting that as a plain
    // failure is the app telling itself nothing was delivered at the moment a retry would print
    // the job twice.
    let mut written: usize = 0;
    while written < payload.len() {
        // 50.13: asked before each write, so a cancel accepted between two writes stops the payload at the
        // boundary rather than after it.
        if let Some(flag) = cancel {
            if flag.load(std::sync::atomic::Ordering::Relaxed) {
                result.bytes_sent = written.min(i32::MAX as usize) as i32;
                result.reason = format!(
                    "TCP send cancelled after {} of {} bytes",
                    written,
                    payload.len()
                );
                result.error = result.reason.clone();
                result.outcome = write_outcome(written).to_string();
                if written > 0 {
                    result.confirmation_level = "unknown".to_string();
                }
                return result;
            }
        }
        // 50.13: a bounded slice, not "whatever the socket takes". One write call can accept the whole
        // payload - on loopback it does - and then there is no second boundary for the flag to be asked at,
        // which is exactly how this witness failed: 4 MB went out in a single write and the loop ended before
        // the cancel was set. 64 KiB is the granularity the cancel is observed at.
        let end = (written + TCP_SEND_CHUNK).min(payload.len());
        match stream.write(&payload[written..end]) {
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

/// Opens the connection, from `local_address` when one is named. `std` cannot bind a source
/// address on `TcpStream::connect_timeout`, which is why `socket2` is a dependency of this crate.
pub(crate) fn connect_tcp_from(
    target: SocketAddr,
    timeout_ms: i32,
    local_address: Option<IpAddr>,
) -> std::io::Result<TcpStream> {
    let timeout = Duration::from_millis(timeout_ms.max(100) as u64);
    let local = match local_address {
        None => return TcpStream::connect_timeout(&target, timeout),
        Some(address) => address,
    };
    // A local address of the other family cannot reach this target at all; say that here rather
    // than letting bind() report a family error the caller would have to decode.
    if local.is_ipv4() != target.is_ipv4() {
        return Err(std::io::Error::new(
            ErrorKind::AddrNotAvailable,
            format!("{local} is not an address this connection could leave from"),
        ));
    }
    let domain = if local.is_ipv4() { Domain::IPV4 } else { Domain::IPV6 };
    let socket = Socket::new(domain, Type::STREAM, Some(Protocol::TCP))?;
    socket.bind(&SocketAddr::new(local, 0).into()).map_err(|error| {
        std::io::Error::new(
            ErrorKind::AddrNotAvailable,
            format!("could not bind to {local}: {error}"),
        )
    })?;
    socket.connect_timeout(&target.into(), timeout)?;
    Ok(socket.into())
}

/// The five answers one TCP connect can give, named as `docs/NETWORK_FAILURE_STATES.md` names
/// them: `open`, `refused`, `timedOut`, `unreachable`, `couldNotSend`. One vocabulary, because two
/// spellings of the same five answers is how a reply starts saying "nothing there" for a phone that
/// could not send.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum ConnectState {
    Open,
    Refused,
    TimedOut,
    Unreachable,
    CouldNotSend,
}

impl ConnectState {
    /// The name that travels to the app.
    pub(crate) fn as_str(self) -> &'static str {
        match self {
            ConnectState::Open => "open",
            ConnectState::Refused => "refused",
            ConnectState::TimedOut => "timedOut",
            ConnectState::Unreachable => "unreachable",
            ConnectState::CouldNotSend => "couldNotSend",
        }
    }
}

/// What one connect failure said, in that vocabulary.
///
/// A local bind failure arrives here as `AddrNotAvailable`, which `connect_tcp_from` also uses for
/// an address of the wrong family: both mean the phone could not send, so both are `couldNotSend`
/// and neither is the printer's answer. A timeout stays `timedOut` and is never folded into
/// `refused`: from here a firewall that DROPs and one that REJECTs look the same, and the state
/// that says "I do not know" is the one that has to stay sayable. An error kind this list does not
/// name is reported as `timedOut` for the same reason - it claims the least.
pub(crate) fn connect_state_of(error: &std::io::Error) -> ConnectState {
    match error.kind() {
        ErrorKind::ConnectionRefused => ConnectState::Refused,
        ErrorKind::TimedOut | ErrorKind::WouldBlock => ConnectState::TimedOut,
        ErrorKind::HostUnreachable | ErrorKind::NetworkUnreachable => ConnectState::Unreachable,
        ErrorKind::AddrNotAvailable
        | ErrorKind::AddrInUse
        | ErrorKind::PermissionDenied
        | ErrorKind::NetworkDown => ConnectState::CouldNotSend,
        _ => ConnectState::TimedOut,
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


#[cfg(test)]
mod tcp_probe_state_tests {
    use super::*;

    /// 51.2a: the reply carries what the connect said, so no caller has to read `reason` text or
    /// fold it into a boolean. A refusal is `refused`; an open port is `open`; a probe that could
    /// not leave the phone is `couldNotSend` and never a claim about the printer.
    #[test]
    fn the_tcp_probe_reply_names_what_the_connect_said() {
        let listener = std::net::TcpListener::bind("127.0.0.1:0").expect("bind");
        let open_port = listener.local_addr().expect("addr").port() as i32;
        let open = tcp_probe("127.0.0.1", open_port, 500);
        assert_eq!(open.state, "open", "a listener accepted the connection");
        assert!(open.port_open);
        drop(listener);

        let closed_port = {
            let listener = std::net::TcpListener::bind("127.0.0.1:0").expect("bind");
            let port = listener.local_addr().expect("addr").port() as i32;
            drop(listener);
            port
        };
        let refused = tcp_probe("127.0.0.1", closed_port, 500);
        assert_eq!(refused.state, "refused", "the host answered and nothing was listening");
        assert!(!refused.port_open);

        // Leaving by an address this phone does not have: the probe never ran, and the state says
        // whose answer that is.
        let unsent = tcp_probe_from("127.0.0.1", open_port, 500, Some("203.0.113.9".parse().expect("addr")));
        assert_eq!(unsent.state, "couldNotSend", "the phone could not send, so the printer was not asked");
        assert_eq!(unsent.error, "BIND_FAILED");
    }
}

#[cfg(test)]
mod local_bind_tests {
    use super::*;

    /// The probe leaves by the address it was given: a listener on loopback sees a loopback peer.
    #[test]
    fn a_probe_that_names_a_local_address_leaves_by_it() {
        let listener = std::net::TcpListener::bind("127.0.0.1:0").expect("listener");
        let port = listener.local_addr().expect("addr").port() as i32;
        let seen = std::sync::Arc::new(std::sync::Mutex::new(String::new()));
        let seen_writer = seen.clone();
        let handle = std::thread::spawn(move || {
            if let Ok((_stream, peer)) = listener.accept() {
                *seen_writer.lock().unwrap() = peer.ip().to_string();
            }
        });

        let result = tcp_probe_from(
            "127.0.0.1",
            port,
            500,
            Some("127.0.0.1".parse().expect("loopback")),
        );
        handle.join().ok();

        assert!(result.ok, "{result:?}");
        assert!(result.port_open, "{result:?}");
        assert_eq!(*seen.lock().unwrap(), "127.0.0.1");
    }

    /// A local address this machine cannot leave from is a probe that did not run. It must not be
    /// reported as a closed port, which is the answer a caller would act on.
    #[test]
    fn a_probe_that_cannot_bind_says_it_did_not_run_instead_of_calling_the_port_closed() {
        // 192.0.2.0/24 is TEST-NET-1: reserved for documentation, never on this machine.
        let result = tcp_probe_from(
            "127.0.0.1",
            9,
            300,
            Some("192.0.2.1".parse().expect("test-net")),
        );
        assert!(!result.ok, "{result:?}");
        assert!(!result.port_open, "{result:?}");
        assert_eq!(result.error, "BIND_FAILED", "{result:?}");
        assert!(result.reason.contains("did not run"), "{result:?}");
    }

    /// No local address is the old behaviour, unchanged: the route table picks, and the answer is
    /// about the port rather than about us.
    #[test]
    fn a_probe_with_no_local_address_is_the_probe_it_always_was() {
        let unbound = tcp_probe("127.0.0.1", 9, 300);
        let explicit_none = tcp_probe_from("127.0.0.1", 9, 300, None);
        assert_eq!(unbound.ok, explicit_none.ok);
        assert_eq!(unbound.port_open, explicit_none.port_open);
        assert_eq!(unbound.reachable, explicit_none.reachable);
        assert_eq!(unbound.reason, explicit_none.reason);
    }
}

#[cfg(test)]
mod connect_state_tests {
    use super::*;

    /// The row this exists for: a port that refused and a host that cannot be reached must not
    /// arrive as the same answer. The two OS errors are driven directly, so this does not depend on
    /// the test host's routing table.
    #[test]
    fn a_refusal_and_an_unreachable_host_are_different_states() {
        let refused = std::io::Error::from(ErrorKind::ConnectionRefused);
        let no_route = std::io::Error::from(ErrorKind::NetworkUnreachable);
        let no_host = std::io::Error::from(ErrorKind::HostUnreachable);
        assert_eq!(connect_state_of(&refused).as_str(), "refused");
        assert_eq!(connect_state_of(&no_route).as_str(), "unreachable");
        assert_eq!(connect_state_of(&no_host).as_str(), "unreachable");
        assert_ne!(
            connect_state_of(&refused),
            connect_state_of(&no_host),
            "the whole point: a refused port is not an unreachable host"
        );
    }

    /// A local bind failure is the phone's problem. Reporting it as a refused port is what sends a
    /// person to reset a printer for a phone fault.
    #[test]
    fn a_local_bind_failure_is_could_not_send_and_not_a_refusal() {
        assert_eq!(
            connect_state_of(&std::io::Error::from(ErrorKind::AddrNotAvailable)).as_str(),
            "couldNotSend"
        );
        assert_ne!(
            connect_state_of(&std::io::Error::from(ErrorKind::AddrNotAvailable)),
            ConnectState::Refused
        );
    }

    /// Silence keeps its own state, and an error kind nobody classified claims the least.
    #[test]
    fn silence_stays_silence_and_an_unknown_error_claims_the_least() {
        assert_eq!(
            connect_state_of(&std::io::Error::from(ErrorKind::TimedOut)).as_str(),
            "timedOut"
        );
        assert_eq!(
            connect_state_of(&std::io::Error::from(ErrorKind::WouldBlock)).as_str(),
            "timedOut"
        );
        assert_eq!(
            connect_state_of(&std::io::Error::from(ErrorKind::Other)).as_str(),
            "timedOut",
            "an unclassified error is not turned into a refusal"
        );
    }
}

#[cfg(test)]
mod thermal_wire_tests {
    use super::tcp_send;
    use std::io::Read;
    use std::net::TcpListener;

    /// Row 44.4, the half a machine can hold. The row's sentence names two real devices; what a
    /// device adds on top of this is the paper, not the bytes. Here the bytes a thermal label is
    /// built from go out over a real TCP connection to a listener in this process, and are read
    /// back off that socket: whatever the app would have put on the wire is what the listener sees.
    #[test]
    fn a_thermal_label_reaches_the_socket_byte_for_byte() {
        // The shape ThermalPrint.zplLabel builds: start, one field, end. A literal on purpose - this
        // pins the wire, and the builder has its own tests (Row44_1*).
        let label: Vec<u8> = b"^XA^FO40,40^FDStore 12^FS^XZ".to_vec();

        let listener = TcpListener::bind("127.0.0.1:0").expect("listener");
        let port = listener.local_addr().expect("addr").port() as i32;
        let reader = std::thread::spawn(move || {
            let (mut stream, _) = listener.accept().expect("accept");
            let mut got = Vec::new();
            stream.read_to_end(&mut got).expect("read");
            got
        });

        let result = tcp_send("127.0.0.1", port, &label, 2000);
        let received = reader.join().expect("reader");

        assert!(result.ok, "{result:?}");
        assert_eq!(result.bytes_sent, label.len() as i32, "{result:?}");
        assert_eq!(
            received, label,
            "the label has to reach the socket exactly as it was built: a transport that reframes, \
             appends a newline or drops the end command prints something the person did not ask for"
        );
    }
}
