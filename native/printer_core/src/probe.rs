//! The connection test's engine side, and the three questions it asks about a host.
//!
//! Item 4 of the migration list. Kotlin used to answer all of them itself:
//! `SocketTcpProber.connect` for a port, `InetAddress.isReachable` for reachability,
//! `InetAddress.getAllByName` for a forward lookup and
//! `InetAddress.getByName(host).canonicalHostName` for a reverse one. The answers move here, and the
//! classification moves with them: a caller that had to read `reason` text to tell "refused" from
//! "timed out" was still deciding, in Kotlin, what the network said.
//!
//! Reachability is the one that cannot be answered exactly as Java answers it. `isReachable` sends
//! an ICMP echo when the process may open a raw socket, and falls back to a TCP echo on port 7 when
//! it may not - which, for an app on Android, is always. This module does the same and says in the
//! result which method actually answered, because a field that reads "reachable" without saying how
//! invites the next reader to believe a ping happened.

use serde::Serialize;
use std::io::ErrorKind;
use socket2::{Domain, Protocol, Socket, Type};
use std::net::{IpAddr, TcpStream, ToSocketAddrs};
use std::time::{Duration, Instant};

/// The five answers a connect attempt can give. Spelled once, here, so the Kotlin side reads a
/// word it did not have to derive.
pub const OUTCOME_OPEN: &str = "open";
pub const OUTCOME_REFUSED: &str = "refused";
pub const OUTCOME_TIMEOUT: &str = "timeout";
pub const OUTCOME_UNREACHABLE: &str = "unreachable";
pub const OUTCOME_ERROR: &str = "error";

/// How a reachability answer was obtained.
pub const METHOD_ICMP: &str = "icmp";
pub const METHOD_TCP_ECHO: &str = "tcp-echo";
pub const METHOD_NONE: &str = "none";

/// The echo port `InetAddress.isReachable` uses when it cannot use ICMP.
pub const TCP_ECHO_PORT: u16 = 7;

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ConnectOutcome {
    pub host: String,
    pub port: i32,
    pub timeout_ms: i32,
    pub outcome: String,
    pub reachable: bool,
    pub port_open: bool,
    pub latency_ms: i32,
    pub reason: String,
    pub error: String,
    /// The interface address the attempt was bound to, or None when it left by whatever the route
    /// table picked. None is what the screen must not read as an ordinary result.
    pub local_address: Option<String>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct HostResolution {
    pub host: String,
    /// Some(true) the name resolves, Some(false) it does not, None the lookup itself failed.
    /// Three answers, not two: Kotlin's `resolve` returned false for a name that does not exist and
    /// null for a lookup that could not be made, and the test screen shows those differently.
    pub resolved: Option<bool>,
    pub addresses: Vec<String>,
    pub reason: String,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ReverseName {
    pub host: String,
    /// The canonical name, or empty when there is none to report - the same empty string the
    /// Kotlin method returned, so a caller's blank check keeps working.
    pub name: String,
    pub ok: bool,
    pub reason: String,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Reachability {
    pub host: String,
    pub timeout_ms: i32,
    /// Some(true) answered, Some(false) did not, None could not be determined.
    pub reachable: Option<bool>,
    pub method: String,
    /// What the ICMP attempt did: "answered", "no reply", or why it could not be tried.
    pub icmp: String,
    pub latency_ms: i32,
    pub reason: String,
}

fn clean_host(host: &str) -> String {
    host.trim().trim_end_matches('.').to_string()
}

/// The five-way answer, decided here. The message is consulted only where the error kind does not
/// carry the meaning: Linux reports "No route to host" as an uncategorized error, and a socket that
/// is refused and a socket that is unreachable are different findings on the test screen.
pub fn classify_connect_error(kind: ErrorKind, message: &str) -> &'static str {
    match kind {
        ErrorKind::ConnectionRefused => OUTCOME_REFUSED,
        ErrorKind::TimedOut | ErrorKind::WouldBlock => OUTCOME_TIMEOUT,
        ErrorKind::HostUnreachable | ErrorKind::NetworkUnreachable => OUTCOME_UNREACHABLE,
        _ => {
            let text = message.to_ascii_lowercase();
            if text.contains("unreachable") || text.contains("no route") {
                OUTCOME_UNREACHABLE
            } else if text.contains("timed out") || text.contains("timeout") {
                OUTCOME_TIMEOUT
            } else if text.contains("refused") {
                OUTCOME_REFUSED
            } else {
                OUTCOME_ERROR
            }
        }
    }
}

/// A refused connection means the host answered and the port did not: reachable, not open.
pub fn reachable_for_outcome(outcome: &str) -> bool {
    matches!(outcome, OUTCOME_OPEN | OUTCOME_REFUSED)
}

pub fn connect_outcome(host: &str, port: i32, timeout_ms: i32) -> ConnectOutcome {
    connect_outcome_from(host, port, timeout_ms, None)
}

/// The same probe, leaving by `local` when an interface is named.
///
/// An address that is not an address is refused here rather than dropped: a caller that named an
/// interface and got a silent fallback would be told the attempt was made on that interface when
/// it was not.
pub fn connect_outcome_from(
    host: &str,
    port: i32,
    timeout_ms: i32,
    local: Option<&str>,
) -> ConnectOutcome {
    let safe_host = clean_host(host);
    let safe_port = port.clamp(1, 65535);
    let safe_timeout = timeout_ms.max(100);
    let mut result = ConnectOutcome {
        host: safe_host.clone(),
        port: safe_port,
        timeout_ms: safe_timeout,
        outcome: OUTCOME_ERROR.to_string(),
        reachable: false,
        port_open: false,
        latency_ms: 0,
        reason: String::new(),
        error: String::new(),
        local_address: local
            .map(|value| value.trim().to_string())
            .filter(|value| !value.is_empty()),
    };
    let local_ip: Option<IpAddr> = match result.local_address.clone() {
        None => None,
        Some(value) => match value.parse::<IpAddr>() {
            Ok(ip) => Some(ip),
            Err(_) => {
                result.outcome = OUTCOME_ERROR.to_string();
                result.reason = format!(
                    "The interface address {value} is not an address, so the attempt was not made."
                );
                result.error = "bad_local_address".to_string();
                return result;
            }
        },
    };
    if safe_host.is_empty() {
        result.reason = "Endpoint host is missing.".to_string();
        result.error = result.reason.clone();
        return result;
    }

    let addresses = match resolve_addresses(&safe_host) {
        Ok(addresses) if !addresses.is_empty() => addresses,
        Ok(_) => {
            result.outcome = OUTCOME_UNREACHABLE.to_string();
            result.reason = format!("The name {} does not resolve to an address.", safe_host);
            result.error = "dns_no_addresses".to_string();
            return result;
        }
        Err(reason) => {
            result.outcome = OUTCOME_UNREACHABLE.to_string();
            result.reason = format!("DNS resolve failed: {reason}");
            result.error = reason;
            return result;
        }
    };

    let started = Instant::now();
    let mut last: Option<(String, String)> = None;
    for address in addresses {
        let socket = std::net::SocketAddr::new(address, safe_port as u16);
        match connect_tcp_from(local_ip, socket, Duration::from_millis(safe_timeout as u64)) {
            Ok(_stream) => {
                result.outcome = OUTCOME_OPEN.to_string();
                result.reachable = true;
                result.port_open = true;
                result.latency_ms = started.elapsed().as_millis().min(i32::MAX as u128) as i32;
                result.reason = format!("Connected to {}:{}", safe_host, safe_port);
                return result;
            }
            Err(error) => {
                let outcome = classify_connect_error(error.kind(), &error.to_string());
                last = Some((outcome.to_string(), error.to_string()));
            }
        }
    }
    result.latency_ms = started.elapsed().as_millis().min(i32::MAX as u128) as i32;
    if let Some((outcome, message)) = last {
        result.reachable = reachable_for_outcome(&outcome);
        result.port_open = false;
        result.outcome = outcome.clone();
        result.reason = if result.reachable {
            format!(
                "Host {} reachable but port {} is closed/refused.",
                safe_host, safe_port
            )
        } else {
            format!("TCP probe failed: {message}")
        };
        result.error = message;
    }
    result
}

/// One connect, bound to `local` when it is named. `std` cannot bind a connect to a source
/// address, so the bound case goes through `socket2` and hands back the stream it opened.
fn connect_tcp_from(
    local: Option<IpAddr>,
    addr: std::net::SocketAddr,
    timeout: Duration,
) -> Result<TcpStream, std::io::Error> {
    let Some(local) = local else {
        return TcpStream::connect_timeout(&addr, timeout);
    };
    let domain = if addr.is_ipv4() { Domain::IPV4 } else { Domain::IPV6 };
    let socket = Socket::new(domain, Type::STREAM, Some(Protocol::TCP))?;
    socket.bind(&std::net::SocketAddr::new(local, 0).into())?;
    socket.connect_timeout(&addr.into(), timeout)?;
    Ok(socket.into())
}

fn resolve_addresses(host: &str) -> Result<Vec<IpAddr>, String> {
    let mut out: Vec<IpAddr> = Vec::new();
    match (host, 0u16).to_socket_addrs() {
        Ok(iter) => {
            for address in iter {
                let ip = address.ip();
                if !out.contains(&ip) {
                    out.push(ip);
                }
            }
            Ok(out)
        }
        Err(error) => Err(error.to_string()),
    }
}

/// A name that does not exist and a lookup that could not be made are different answers, and the
/// difference is the reason text getaddrinfo gives: "Name or service not known" is the first,
/// anything else (no resolver, a broken network) is the second.
fn name_does_not_exist(message: &str) -> bool {
    let text = message.to_ascii_lowercase();
    text.contains("name or service not known")
        || text.contains("nodename nor servname")
        || text.contains("no address associated")
        || text.contains("not known")
}

pub fn resolve_host(host: &str) -> HostResolution {
    let safe_host = clean_host(host);
    let mut result = HostResolution {
        host: safe_host.clone(),
        resolved: None,
        addresses: Vec::new(),
        reason: String::new(),
    };
    if safe_host.is_empty() {
        result.resolved = Some(false);
        result.reason = "Host is missing.".to_string();
        return result;
    }
    match resolve_addresses(&safe_host) {
        Ok(addresses) if !addresses.is_empty() => {
            result.resolved = Some(true);
            result.addresses = addresses.iter().map(|ip| ip.to_string()).collect();
            result.reason = format!("{} resolves to {} address(es).", safe_host, addresses.len());
        }
        Ok(_) => {
            result.resolved = Some(false);
            result.reason = format!("{} resolved to no address.", safe_host);
        }
        Err(message) => {
            result.resolved = if name_does_not_exist(&message) {
                Some(false)
            } else {
                None
            };
            result.reason = message;
        }
    }
    result
}

/// The canonical name of a host, or empty when there is none to report.
///
/// Kotlin asked `canonicalHostName` and threw the answer away when it equalled the input, so a
/// printer that has no reverse record is reported as blank rather than as its own address. That
/// rule is kept, because the discovery fingerprint already stores the blank.
pub fn reverse_dns(host: &str) -> ReverseName {
    let safe_host = clean_host(host);
    let mut result = ReverseName {
        host: safe_host.clone(),
        name: String::new(),
        ok: false,
        reason: String::new(),
    };
    if safe_host.is_empty() {
        result.reason = "Host is missing.".to_string();
        return result;
    }
    let address = match safe_host.parse::<IpAddr>() {
        Ok(address) => address,
        Err(_) => match resolve_addresses(&safe_host) {
            Ok(addresses) if !addresses.is_empty() => addresses[0],
            Ok(_) => {
                result.reason = format!("{} resolved to no address.", safe_host);
                return result;
            }
            Err(message) => {
                result.reason = message;
                return result;
            }
        },
    };
    match lookup_name(address) {
        Ok(name) => {
            let trimmed = name.trim().trim_end_matches('.').to_string();
            if trimmed.is_empty() {
                result.reason = "No name is published for this address.".to_string();
            } else if trimmed.eq_ignore_ascii_case(&safe_host) {
                result.reason = "The published name is the address itself.".to_string();
            } else {
                result.name = trimmed;
                result.ok = true;
                result.reason = "Reverse lookup answered.".to_string();
            }
        }
        Err(message) => result.reason = message,
    }
    result
}

pub fn reachable(host: &str, timeout_ms: i32) -> Reachability {
    let safe_host = clean_host(host);
    let safe_timeout = timeout_ms.max(100);
    let mut result = Reachability {
        host: safe_host.clone(),
        timeout_ms: safe_timeout,
        reachable: None,
        method: METHOD_NONE.to_string(),
        icmp: String::new(),
        latency_ms: 0,
        reason: String::new(),
    };
    if safe_host.is_empty() {
        result.reason = "Host is missing.".to_string();
        result.icmp = "not attempted: no host".to_string();
        return result;
    }
    let address = match safe_host.parse::<IpAddr>() {
        Ok(address) => address,
        Err(_) => match resolve_addresses(&safe_host) {
            Ok(addresses) if !addresses.is_empty() => addresses[0],
            Ok(_) => {
                result.reason = format!("{} resolved to no address.", safe_host);
                result.icmp = "not attempted: no address".to_string();
                return result;
            }
            Err(message) => {
                result.reason = message;
                result.icmp = "not attempted: no address".to_string();
                return result;
            }
        },
    };

    let started = Instant::now();
    match icmp_echo(address, safe_timeout) {
        Ok(true) => {
            result.reachable = Some(true);
            result.method = METHOD_ICMP.to_string();
            result.icmp = "answered".to_string();
            result.latency_ms = started.elapsed().as_millis().min(i32::MAX as u128) as i32;
            result.reason = format!("ICMP echo answered by {}", address);
            return result;
        }
        Ok(false) => {
            result.reachable = Some(false);
            result.method = METHOD_ICMP.to_string();
            result.icmp = "no reply".to_string();
            result.latency_ms = started.elapsed().as_millis().min(i32::MAX as u128) as i32;
            result.reason = format!("ICMP echo sent to {} and nothing answered", address);
            return result;
        }
        Err(note) => result.icmp = note,
    }

    let started = Instant::now();
    let socket = std::net::SocketAddr::new(address, TCP_ECHO_PORT);
    let (reachable, reason) =
        match TcpStream::connect_timeout(&socket, Duration::from_millis(safe_timeout as u64)) {
            Ok(_stream) => (
                Some(true),
                format!("{} accepted the TCP echo connection", address),
            ),
            Err(error) => {
                let outcome = classify_connect_error(error.kind(), &error.to_string());
                match outcome {
                    OUTCOME_REFUSED => (
                        Some(true),
                        format!("{} refused the TCP echo port, so the host answered", address),
                    ),
                    OUTCOME_TIMEOUT => (
                        Some(false),
                        format!("{} did not answer the TCP echo connection", address),
                    ),
                    OUTCOME_UNREACHABLE => (
                        Some(false),
                        format!("{} is not reachable on this network", address),
                    ),
                    _ => (None, format!("The TCP echo attempt failed: {error}")),
                }
            }
        };
    result.latency_ms = started.elapsed().as_millis().min(i32::MAX as u128) as i32;
    result.reachable = reachable;
    result.method = METHOD_TCP_ECHO.to_string();
    result.reason = reason;
    result
}

// --- ICMP and the reverse lookup ----------------------------------------------------------------
//
// Declared against libc directly rather than through a crate: six calls and five constants, and the
// engine's dependency list is a decision, not a convenience.

#[cfg(unix)]
mod sys {
    pub type SockLen = u32;

    #[repr(C)]
    pub struct SockAddrIn {
        pub sin_family: u16,
        pub sin_port: u16,
        pub sin_addr: u32,
        pub sin_zero: [u8; 8],
    }

    #[repr(C)]
    pub struct PollFd {
        pub fd: i32,
        pub events: i16,
        pub revents: i16,
    }

    pub const AF_INET: i32 = 2;
    pub const SOCK_RAW: i32 = 3;
    pub const IPPROTO_ICMP: i32 = 1;
    pub const POLLIN: i16 = 1;

    extern "C" {
        pub fn socket(domain: i32, kind: i32, protocol: i32) -> i32;
        pub fn sendto(
            fd: i32,
            buf: *const u8,
            len: usize,
            flags: i32,
            addr: *const SockAddrIn,
            addrlen: SockLen,
        ) -> isize;
        pub fn recvfrom(
            fd: i32,
            buf: *mut u8,
            len: usize,
            flags: i32,
            addr: *mut SockAddrIn,
            addrlen: *mut SockLen,
        ) -> isize;
        pub fn poll(fds: *mut PollFd, nfds: u64, timeout: i32) -> i32;
        pub fn close(fd: i32) -> i32;
        pub fn getnameinfo(
            addr: *const SockAddrIn,
            addrlen: SockLen,
            host: *mut u8,
            hostlen: u32,
            service: *mut u8,
            servicelen: u32,
            flags: i32,
        ) -> i32;
    }
}

/// The RFC 1071 one's-complement checksum an ICMP header carries.
pub fn icmp_checksum(bytes: &[u8]) -> u16 {
    let mut sum: u32 = 0;
    let mut index = 0;
    while index + 1 < bytes.len() {
        sum += u32::from(u16::from_be_bytes([bytes[index], bytes[index + 1]]));
        index += 2;
    }
    if index < bytes.len() {
        sum += u32::from(u16::from_be_bytes([bytes[index], 0]));
    }
    while sum >> 16 != 0 {
        sum = (sum & 0xffff) + (sum >> 16);
    }
    !(sum as u16)
}

/// An ICMP echo request: type 8, code 0, checksum, identifier, sequence, payload.
pub fn icmp_echo_request(identifier: u16, sequence: u16, payload: &[u8]) -> Vec<u8> {
    let mut packet = Vec::with_capacity(8 + payload.len());
    packet.push(8);
    packet.push(0);
    packet.extend_from_slice(&[0, 0]);
    packet.extend_from_slice(&identifier.to_be_bytes());
    packet.extend_from_slice(&sequence.to_be_bytes());
    packet.extend_from_slice(payload);
    let checksum = icmp_checksum(&packet);
    packet[2..4].copy_from_slice(&checksum.to_be_bytes());
    packet
}

/// A raw socket delivers the IP header before the ICMP message, so the message starts at the
/// header's own length. Returns (type, identifier, sequence) for an echo reply.
pub fn parse_icmp_reply(buffer: &[u8]) -> Option<(u8, u16, u16)> {
    if buffer.is_empty() {
        return None;
    }
    let header_len = usize::from(buffer[0] & 0x0f) * 4;
    if header_len == 0 || buffer.len() < header_len + 8 {
        return None;
    }
    let icmp = &buffer[header_len..];
    Some((
        icmp[0],
        u16::from_be_bytes([icmp[4], icmp[5]]),
        u16::from_be_bytes([icmp[6], icmp[7]]),
    ))
}

#[cfg(unix)]
fn icmp_echo(address: IpAddr, timeout_ms: i32) -> Result<bool, String> {
    let target = match address {
        IpAddr::V4(v4) => v4,
        IpAddr::V6(_) => return Err("not attempted: ICMP echo is IPv4 only here".to_string()),
    };
    let fd = unsafe { sys::socket(sys::AF_INET, sys::SOCK_RAW, sys::IPPROTO_ICMP) };
    if fd < 0 {
        let error = std::io::Error::last_os_error();
        return Err(format!(
            "unavailable: raw socket refused ({error}) - an app may not open one, so the TCP echo fallback answered"
        ));
    }
    let identifier = (std::process::id() & 0xffff) as u16;
    let sequence: u16 = 1;
    let packet = icmp_echo_request(identifier, sequence, b"tolbaprint");
    let sockaddr = sys::SockAddrIn {
        sin_family: sys::AF_INET as u16,
        sin_port: 0,
        sin_addr: u32::from_ne_bytes(target.octets()),
        sin_zero: [0; 8],
    };
    let sent = unsafe {
        sys::sendto(
            fd,
            packet.as_ptr(),
            packet.len(),
            0,
            &sockaddr,
            std::mem::size_of::<sys::SockAddrIn>() as sys::SockLen,
        )
    };
    if sent < 0 {
        let error = std::io::Error::last_os_error();
        unsafe { sys::close(fd) };
        return Err(format!(
            "unavailable: the echo request could not be sent ({error})"
        ));
    }
    let mut poll_fd = sys::PollFd {
        fd,
        events: sys::POLLIN,
        revents: 0,
    };
    let ready = unsafe { sys::poll(&mut poll_fd, 1, timeout_ms) };
    if ready <= 0 {
        unsafe { sys::close(fd) };
        return Ok(false);
    }
    let mut buffer = [0u8; 512];
    let mut addrlen = std::mem::size_of::<sys::SockAddrIn>() as sys::SockLen;
    let mut from = sys::SockAddrIn {
        sin_family: 0,
        sin_port: 0,
        sin_addr: 0,
        sin_zero: [0; 8],
    };
    let received = unsafe {
        sys::recvfrom(
            fd,
            buffer.as_mut_ptr(),
            buffer.len(),
            0,
            &mut from,
            &mut addrlen,
        )
    };
    unsafe { sys::close(fd) };
    if received <= 0 {
        return Ok(false);
    }
    let bytes = &buffer[..received as usize];
    match parse_icmp_reply(bytes) {
        Some((0, reply_id, reply_sequence))
            if reply_id == identifier && reply_sequence == sequence =>
        {
            Ok(true)
        }
        Some(_) => Ok(false),
        None => Ok(false),
    }
}

#[cfg(not(unix))]
fn icmp_echo(_address: IpAddr, _timeout_ms: i32) -> Result<bool, String> {
    Err("unavailable: no ICMP on this platform, so the TCP echo fallback answered".to_string())
}

/// The published name for an address, through getnameinfo. Declared for the same reason the socket
/// calls are: one call, and no new dependency for it.
#[cfg(unix)]
fn lookup_name(address: IpAddr) -> Result<String, String> {
    match address {
        IpAddr::V4(v4) => {
            let sockaddr = sys::SockAddrIn {
                sin_family: sys::AF_INET as u16,
                sin_port: 0,
                sin_addr: u32::from_ne_bytes(v4.octets()),
                sin_zero: [0; 8],
            };
            let mut buffer = [0u8; 256];
            let code = unsafe {
                sys::getnameinfo(
                    &sockaddr,
                    std::mem::size_of::<sys::SockAddrIn>() as sys::SockLen,
                    buffer.as_mut_ptr(),
                    buffer.len() as u32,
                    std::ptr::null_mut(),
                    0,
                    0,
                )
            };
            if code != 0 {
                return Err(format!("Reverse lookup failed with getnameinfo code {code}."));
            }
            let end = buffer
                .iter()
                .position(|byte| *byte == 0)
                .unwrap_or(buffer.len());
            Ok(String::from_utf8_lossy(&buffer[..end]).to_string())
        }
        IpAddr::V6(_) => Err("Reverse lookup is IPv4 only here.".to_string()),
    }
}

#[cfg(not(unix))]
fn lookup_name(_address: IpAddr) -> Result<String, String> {
    Err("Reverse lookup is not available on this platform.".to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_connect_outcome_names_the_interface_it_left_by() {
        // A listener on loopback: reachable when the attempt is allowed to leave normally, and not
        // reachable when it is bound to an address this machine does not have. The outcome says
        // which address it left by in both cases, so a screen can never attribute a failure to a
        // network the attempt never used.
        let listener = std::net::TcpListener::bind("127.0.0.1:0").expect("a loopback listener");
        let port = listener.local_addr().expect("an address").port() as i32;

        let bound_here = connect_outcome_from("127.0.0.1", port, 500, Some("127.0.0.1"));
        assert_eq!(bound_here.outcome, OUTCOME_OPEN, "{}", bound_here.reason);
        assert_eq!(bound_here.local_address.as_deref(), Some("127.0.0.1"));

        let bound_elsewhere = connect_outcome_from("127.0.0.1", port, 500, Some("203.0.113.9"));
        assert_ne!(
            bound_elsewhere.outcome, OUTCOME_OPEN,
            "an attempt bound to a foreign address must not read as open"
        );
        assert_eq!(
            bound_elsewhere.local_address.as_deref(),
            Some("203.0.113.9"),
            "the outcome names the address it was bound to, not the one that answered"
        );

        // An interface address that is not an address is refused, not dropped: a silent fallback
        // would report the attempt as having left by an interface it never used.
        let nonsense = connect_outcome_from("127.0.0.1", port, 500, Some("not-an-address"));
        assert_eq!(nonsense.outcome, OUTCOME_ERROR);
        assert_eq!(nonsense.error, "bad_local_address");
    }

    #[test]
    fn a_refused_connection_is_reachable_but_not_open() {
        let outcome = classify_connect_error(ErrorKind::ConnectionRefused, "Connection refused");
        assert_eq!(outcome, OUTCOME_REFUSED);
        assert!(reachable_for_outcome(outcome));
    }

    #[test]
    fn a_timeout_is_not_reachable() {
        let outcome = classify_connect_error(ErrorKind::TimedOut, "Connection timed out");
        assert_eq!(outcome, OUTCOME_TIMEOUT);
        assert!(!reachable_for_outcome(outcome));
    }

    #[test]
    fn no_route_to_host_reads_as_unreachable_even_when_the_kind_is_uncategorized() {
        let outcome = classify_connect_error(ErrorKind::Other, "No route to host");
        assert_eq!(outcome, OUTCOME_UNREACHABLE);
        assert!(!reachable_for_outcome(outcome));
    }

    #[test]
    fn an_unknown_failure_stays_an_error_rather_than_guessing() {
        let outcome = classify_connect_error(ErrorKind::Other, "something else entirely");
        assert_eq!(outcome, OUTCOME_ERROR);
        assert!(!reachable_for_outcome(outcome));
    }

    #[test]
    fn an_open_outcome_is_reachable_and_open() {
        assert!(reachable_for_outcome(OUTCOME_OPEN));
    }

    #[test]
    fn localhost_resolves_to_a_loopback_address() {
        let result = resolve_host("localhost");
        assert_eq!(result.resolved, Some(true), "reason: {}", result.reason);
        assert!(!result.addresses.is_empty());
        assert!(result
            .addresses
            .iter()
            .all(|address| address.parse::<IpAddr>().is_ok()));
    }

    #[test]
    fn a_missing_host_is_a_resolution_failure_not_a_lookup_error() {
        let result = resolve_host("");
        assert_eq!(result.resolved, Some(false));
        assert!(result.addresses.is_empty());
    }

    #[test]
    fn a_name_that_cannot_exist_does_not_resolve() {
        // RFC 2606 reserves .invalid: this can never be a real name, so the answer is about the
        // resolver rather than about anyone's network.
        let result = resolve_host("no-such-printer.invalid");
        assert_eq!(result.resolved, Some(false), "reason: {}", result.reason);
        assert!(result.addresses.is_empty());
    }

    #[test]
    fn the_lookup_error_text_separates_a_missing_name_from_a_broken_lookup() {
        assert!(name_does_not_exist(
            "failed to lookup address information: Name or service not known"
        ));
        assert!(name_does_not_exist(
            "nodename nor servname provided, or not known"
        ));
        assert!(!name_does_not_exist("Temporary failure in name resolution"));
    }

    #[test]
    fn a_connect_to_a_closed_local_port_is_refused_and_reachable() {
        let result = connect_outcome("127.0.0.1", 9, 500);
        assert_eq!(result.outcome, OUTCOME_REFUSED, "reason: {}", result.reason);
        assert!(result.reachable);
        assert!(!result.port_open);
    }

    #[test]
    fn a_missing_host_is_an_error_with_a_reason() {
        let result = connect_outcome("", 9100, 500);
        assert_eq!(result.outcome, OUTCOME_ERROR);
        assert!(result.reason.contains("missing"));
    }

    #[test]
    fn the_icmp_checksum_matches_the_published_example() {
        // RFC 1071's own worked example.
        let bytes = [0x00u8, 0x01, 0xf2, 0x03, 0xf4, 0xf5, 0xf6, 0xf7];
        assert_eq!(icmp_checksum(&bytes), 0x220d);
    }

    #[test]
    fn an_echo_request_verifies_against_its_own_checksum() {
        let packet = icmp_echo_request(0x1234, 0x0001, b"tolbaprint");
        assert_eq!(packet[0], 8);
        assert_eq!(packet[1], 0);
        assert_eq!(&packet[4..6], &[0x12, 0x34]);
        assert_eq!(&packet[6..8], &[0x00, 0x01]);
        // A packet whose checksum is correct sums to zero over the whole message.
        assert_eq!(icmp_checksum(&packet), 0);
    }

    #[test]
    fn a_reply_is_read_past_the_ip_header() {
        let mut buffer = vec![0x45u8; 20];
        buffer.extend_from_slice(&[0, 0, 0, 0, 0x12, 0x34, 0x00, 0x01, 0, 0, 0, 0]);
        assert_eq!(parse_icmp_reply(&buffer), Some((0, 0x1234, 0x0001)));
    }

    #[test]
    fn a_short_buffer_is_not_a_reply() {
        assert_eq!(parse_icmp_reply(&[]), None);
        assert_eq!(parse_icmp_reply(&[0x45, 0, 0]), None);
    }

    #[test]
    fn reachability_states_which_method_answered() {
        let result = reachable("127.0.0.1", 400);
        assert!(
            result.method == METHOD_TCP_ECHO || result.method == METHOD_ICMP,
            "method: {}",
            result.method
        );
        assert_eq!(
            result.reachable,
            Some(true),
            "reason: {} / icmp: {}",
            result.reason,
            result.icmp
        );
        assert!(!result.icmp.is_empty());
    }

    #[test]
    fn a_missing_host_cannot_be_probed() {
        let result = reachable("", 200);
        assert_eq!(result.method, METHOD_NONE);
        assert_eq!(result.reachable, None);
    }
}
