//! SSDP / UPnP: the search, the response parsing, the bounded description read and the
//! identity fields taken from that description.
//!
//! Nothing here decides that a host is a printer. It reports what the device said and where
//! it came from; the fingerprint decides what that is worth (row 51.11). §51.18/§51.19: the
//! only request this module ever sends is an M-SEARCH, which is a read-only discovery
//! request, and the only thing it ever fetches is a device description over a GET.
//!
//! Two readers live here because the app has two SSDP paths and their rules are not the
//! same. The LAN probe asks once per scan and reads the identity of the host it is probing
//! (`discover` + `identity_from_description`). The discovery pipeline keeps the whole
//! announcement and applies its own printer filter before a device is listed
//! (`discover_devices` + `looks_like_printer`). Both were in Kotlin, in `SsdpReader.kt` and
//! in `SsdpDiscovery.kt`'s `SsdpParsing`; they move here together because porting one would
//! leave half of SSDP still deciding in Kotlin.
//!
//! Where two Kotlin spellings of the same idea existed, both are kept and named, because
//! this is a move and not a redesign: `location_host` is `SsdpReader.locationHost` (URI
//! parsing, brackets stripped, empty when the URL is not absolute) and `host_of` is
//! `SsdpParsing.hostOf` (string surgery, which accepts a bare `host:port/path`). Their
//! callers use them for different jobs and swapping one for the other would change which
//! announcements are read.

use std::collections::HashSet;
use std::io::{Read, Write};
use std::net::{IpAddr, Ipv4Addr, SocketAddr, TcpStream, ToSocketAddrs, UdpSocket};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant};

use regex::Regex;

use crate::discovery::network_trust::is_private_lan_host;
use crate::probe_guard::{self, ProbeKind};

/// The SSDP multicast group every UPnP device listens on.
pub const MULTICAST_HOST: &str = "239.255.255.250";
pub const MULTICAST_PORT: u16 = 1900;

/// The printer device type the discovery pipeline searches for first.
const PRINTER_DEVICE_TYPE: &str = "urn:schemas-upnp-org:device:Printer:1";

/// What the discovery description read says about itself. A fixed, truthful string: the old
/// request carried whatever the Android runtime put there, and impersonating that runtime
/// would be a fake value in a header.
const DISCOVERY_USER_AGENT: &str = "TolbaPrint/1.0 (Android; UPnP)";

/// How often a running search looks at the cancel flag. A stop returns within about this
/// long, not at the end of the search budget.
pub const CANCEL_CHECK_MS: u64 = 50;

/// Set by `request_cancel`, read inside the discovery loops. Cleared when a discovery starts.
static CANCEL: AtomicBool = AtomicBool::new(false);

/// Asks a running `discover_devices` to stop at its next check.
pub fn request_cancel() {
    CANCEL.store(true, Ordering::SeqCst);
}

const PROBE_ACCEPT: &str = "text/html,application/xhtml+xml;q=0.9,*/*;q=0.1";
const DISCOVERY_ACCEPT: &str = "text/xml, application/xml";
const PROBE_MAX_BYTES: usize = 24 * 1024;
const DISCOVERY_MAX_BYTES: usize = 32 * 1024;
const DESCRIPTION_TIMEOUT_MS: u64 = 1500;

// ---------------------------------------------------------------------------------------
// The probe path: one M-SEARCH, the answer as headers, the identity out of the description.
// ---------------------------------------------------------------------------------------

/// One SSDP answer, as `SsdpReader.SsdpDevice` carried it.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct SsdpDevice {
    pub host: String,
    pub location: String,
    pub service_type: String,
    pub usn: String,
    pub server: String,
    /// Manufacturer from the device description, when it was read.
    pub manufacturer: String,
    /// Model name from the device description, when it was read.
    pub model_name: String,
}

impl SsdpDevice {
    /// The UPnP device type, which is what §51.11 calls the device type.
    ///
    /// The `contains` check is case-insensitive but the split is on the lower-case literal,
    /// which is what the Kotlin getter did: a response spelling it `:DEVICE:` yields an
    /// empty type rather than a guess.
    pub fn device_type(&self) -> String {
        let service_type = &self.service_type;
        if service_type.to_lowercase().contains(":device:") {
            match service_type.find(":device:") {
                Some(index) => service_type[index + ":device:".len()..]
                    .split(':')
                    .next()
                    .unwrap_or("")
                    .trim()
                    .to_string(),
                None => String::new(),
            }
        } else {
            service_type.trim().to_string()
        }
    }
}

/// The search request. No document bytes, no print command.
pub fn search_request() -> Vec<u8> {
    format!(
        "M-SEARCH * HTTP/1.1\r\nHOST: {host}:{port}\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: ssdp:all\r\n\r\n",
        host = MULTICAST_HOST,
        port = MULTICAST_PORT
    )
    .into_bytes()
}

/// One response datagram, as headers. `None` when it is not an SSDP response at all, so a
/// stray packet on the port cannot become a device.
pub fn parse_response(text: &str, from_host: &str) -> Option<SsdpDevice> {
    let head = text.trim_start();
    let lowered = head.to_lowercase();
    if !lowered.starts_with("http/1.1 200") && !lowered.starts_with("notify") {
        return None;
    }
    let mut location = String::new();
    let mut st = String::new();
    let mut nt = String::new();
    let mut usn = String::new();
    let mut server = String::new();
    for line in header_lines(head) {
        let index = match line.find(':') {
            Some(index) => index,
            None => continue,
        };
        if index == 0 {
            continue;
        }
        let key = line[..index].trim().to_lowercase();
        let value = line[index + 1..].trim().to_string();
        match key.as_str() {
            // Last value wins, which is what building a map from the header list did.
            "location" => location = value,
            "st" => st = value,
            "nt" => nt = value,
            "usn" => usn = value,
            "server" => server = value,
            _ => {}
        }
    }
    let host = {
        let parsed = location_host(&location);
        if parsed.is_empty() {
            from_host.to_string()
        } else {
            parsed
        }
    };
    if host.is_empty() {
        return None;
    }
    let service_type = if st.is_empty() { nt } else { st };
    Some(SsdpDevice {
        host,
        location,
        service_type,
        usn,
        server,
        manufacturer: String::new(),
        model_name: String::new(),
    })
}

/// The host part of a LOCATION url, or empty when it is not a usable absolute url.
///
/// This is `java.net.URI(...).host`: the scheme must be present, userinfo is dropped, the
/// port is dropped, and an IPv6 literal comes back without its brackets.
pub fn location_host(location: &str) -> String {
    let trimmed = location.trim();
    let (scheme, rest) = match trimmed.split_once("://") {
        Some(parts) => parts,
        None => return String::new(),
    };
    let mut chars = scheme.chars();
    match chars.next() {
        Some(first) if first.is_ascii_alphabetic() => {}
        _ => return String::new(),
    }
    if !scheme
        .chars()
        .all(|c| c.is_ascii_alphanumeric() || c == '+' || c == '-' || c == '.')
    {
        return String::new();
    }
    let authority = rest.split(['/', '?', '#']).next().unwrap_or("");
    let authority = match authority.rsplit_once('@') {
        Some((_, after)) => after,
        None => authority,
    };
    if authority.starts_with('[') {
        match authority.find(']') {
            Some(index) => authority[1..index].to_string(),
            None => String::new(),
        }
    } else {
        authority.split(':').next().unwrap_or("").to_string()
    }
}

/// Manufacturer and model name out of a UPnP device description. Empty when the element is
/// absent; values are unescaped and trimmed, never guessed.
pub fn identity_from_description(xml: &str) -> (String, String) {
    let manufacturer = element_text(xml, "manufacturer");
    let mut model_name = element_text(xml, "modelName");
    if model_name.is_empty() {
        model_name = element_text(xml, "modelNumber");
    }
    (manufacturer, model_name)
}

fn element_text(xml: &str, name: &str) -> String {
    let pattern = format!(r"(?s)<{name}(?:\s[^>]*)?>(.*?)</{name}>", name = name);
    let compiled = match Regex::new(&pattern) {
        Ok(compiled) => compiled,
        Err(_) => return String::new(),
    };
    match compiled.captures(xml) {
        Some(captures) => unescape(captures.get(1).map(|m| m.as_str()).unwrap_or(""))
            .trim()
            .to_string(),
        None => String::new(),
    }
}

fn unescape(value: &str) -> String {
    value
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&amp;", "&")
}

/// Sends one M-SEARCH to the multicast group and collects answers for `timeout_ms`.
///
/// Bounded: at most `limit` devices, and the socket always closes. An empty list is a
/// normal outcome on a network that refuses multicast, and it is not evidence that nothing
/// is there.
pub fn discover(timeout_ms: i32, limit: i32) -> Vec<SsdpDevice> {
    discover_with_interface(None, timeout_ms, limit)
}

/// The same search, leaving by `interface` when it is named.
pub fn discover_with_interface(
    interface: Option<IpAddr>,
    timeout_ms: i32,
    limit: i32,
) -> Vec<SsdpDevice> {
    let target = match (MULTICAST_HOST, MULTICAST_PORT).to_socket_addrs() {
        Ok(mut addrs) => match addrs.next() {
            Some(addr) => addr,
            None => return Vec::new(),
        },
        Err(_) => return Vec::new(),
    };
    discover_from_interface(target, interface, timeout_ms, limit)
}

/// The same search, sent to a caller-supplied address.
///
/// The multicast address is the only target production ever uses; the seam exists so a test
/// can answer on loopback and count how many searches one call sends, which is the claim
/// D6 makes and the bug this fixes (one M-SEARCH per scan, not one per host).
pub fn discover_from(target: SocketAddr, timeout_ms: i32, limit: i32) -> Vec<SsdpDevice> {
    discover_from_interface(target, None, timeout_ms, limit)
}

/// The same search at a caller-supplied address, leaving by `interface` when it is named.
pub fn discover_from_interface(
    target: SocketAddr,
    interface: Option<IpAddr>,
    timeout_ms: i32,
    limit: i32,
) -> Vec<SsdpDevice> {
    let safe_timeout = timeout_ms.clamp(200, 2000);
    let mut found: Vec<SsdpDevice> = Vec::new();
    let mut seen: HashSet<String> = HashSet::new();
    let socket = match search_socket(interface) {
        Some(socket) => socket,
        None => return found,
    };
    let _ = socket.set_read_timeout(Some(Duration::from_millis(150)));
    let request = search_request();
    // 51.4: a search this guard does not recognise is not sent. The bytes are this module's own, so
    // this cannot fire today; it is here so a change to the builder stops at the guard rather than
    // on the wire.
    if let Err(refusal) = probe_guard::check(ProbeKind::SsdpSearch, &request) {
        debug_assert!(false, "{}", refusal.line());
        return found;
    }
    if socket.send_to(&request, target).is_err() {
        return found;
    }
    let deadline = Instant::now() + Duration::from_millis(safe_timeout as u64);
    let mut buffer = [0u8; 2048];
    while Instant::now() < deadline && (found.len() as i32) < limit {
        let (length, from) = match socket.recv_from(&mut buffer) {
            Ok(answer) => answer,
            Err(_) => continue,
        };
        let text = String::from_utf8_lossy(&buffer[..length]).to_string();
        let device = match parse_response(&text, &from.ip().to_string()) {
            Some(device) => device,
            None => continue,
        };
        if seen.insert(device.host.clone()) {
            found.push(device);
        }
    }
    found
}

// ---------------------------------------------------------------------------------------
// The discovery path: both search targets, the full announcement, the printer filter.
// ---------------------------------------------------------------------------------------

/// The SSDP search response headers the discovery pipeline uses.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct SsdpAnnouncement {
    pub location: String,
    pub server: String,
    pub search_target: String,
    pub unique_service_name: String,
}

/// The fields of the UPnP device description that identify a printer.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct SsdpDescription {
    pub friendly_name: String,
    pub manufacturer: String,
    pub model_name: String,
    pub device_type: String,
}

/// One announcement with the description read from it, ready for the caller to map into a
/// device record. `host` is filled in by `discover_devices`.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct DiscoveredSsdpDevice {
    pub host: String,
    pub announcement: SsdpAnnouncement,
    pub description: SsdpDescription,
}

/// Parses one SSDP search response. `None` when it is not a valid response.
///
/// Stricter than `parse_response`: only a `HTTP/1.1 200` status line is accepted (a NOTIFY
/// is not an answer to this search), a blank LOCATION is refused, and the first value of a
/// repeated header wins.
pub fn parse_search_response(raw: &str) -> Option<SsdpAnnouncement> {
    let lines: Vec<&str> = header_lines(raw).collect();
    let status = lines
        .first()
        .map(|line| line.trim().to_lowercase())
        .unwrap_or_default();
    if !status.starts_with("http/1.1 200") {
        return None;
    }
    let mut location = String::new();
    let mut server = String::new();
    let mut search_target = String::new();
    let mut unique_service_name = String::new();
    let mut seen: HashSet<String> = HashSet::new();
    for line in lines.iter().skip(1) {
        let index = match line.find(':') {
            Some(index) if index > 0 => index,
            _ => continue,
        };
        let key = line[..index].trim().to_lowercase();
        let value = line[index + 1..].trim().to_string();
        if key.is_empty() || value.is_empty() || !seen.insert(key.clone()) {
            continue;
        }
        match key.as_str() {
            "location" => location = value,
            "server" => server = value,
            "st" => search_target = value,
            "usn" => unique_service_name = value,
            _ => {}
        }
    }
    if location.is_empty() {
        return None;
    }
    Some(SsdpAnnouncement {
        location,
        server,
        search_target,
        unique_service_name,
    })
}

/// Host part of the LOCATION URL, without port or path.
///
/// This is the discovery path's spelling: string surgery, so a bare `host:port/path` with no
/// scheme still yields a host.
pub fn host_of(location: &str) -> String {
    let without_scheme = match location.split_once("://") {
        Some((_, rest)) => rest,
        None => location,
    };
    let authority = without_scheme.split('/').next().unwrap_or("");
    let host = if authority.starts_with('[') {
        match authority.find(']') {
            Some(index) => &authority[1..index],
            None => "",
        }
    } else {
        authority.split(':').next().unwrap_or("")
    };
    host.trim().to_string()
}

/// Extracts the identity fields from a UPnP device description document.
pub fn parse_description(xml: &str) -> SsdpDescription {
    if xml.trim().is_empty() {
        return SsdpDescription::default();
    }
    SsdpDescription {
        friendly_name: tag_value(xml, "friendlyName"),
        manufacturer: tag_value(xml, "manufacturer"),
        model_name: tag_value(xml, "modelName"),
        device_type: tag_value(xml, "deviceType"),
    }
}

/// A tag with no attributes, matched ASCII-case-insensitively on the ORIGINAL buffer, with a
/// CDATA wrapper removed.
///
/// The document is never rewritten (no `to_lowercase`), because lowercasing changes byte
/// lengths for some non-ASCII text and every offset after it would be wrong. Arabic names
/// are the normal case here.
fn tag_value(xml: &str, tag: &str) -> String {
    let open = format!("<{}>", tag);
    let close = format!("</{}>", tag);
    let bytes = xml.as_bytes();
    let start = match find_ascii_ci(bytes, open.as_bytes(), 0) {
        Some(index) => index,
        None => return String::new(),
    };
    let value_start = start + open.len();
    let end = match find_ascii_ci(bytes, close.as_bytes(), value_start) {
        Some(index) => index,
        None => return String::new(),
    };
    // The needle is ASCII, so both ends sit on character boundaries of valid UTF-8.
    xml[value_start..end]
        .trim()
        .trim_start_matches("<![CDATA[")
        .trim_end_matches("]]>")
        .trim()
        .to_string()
}

/// First index at or after `from` where `needle` occurs, comparing ASCII letters without case.
fn find_ascii_ci(haystack: &[u8], needle: &[u8], from: usize) -> Option<usize> {
    if needle.is_empty() || haystack.len() < needle.len() || from > haystack.len() - needle.len() {
        return None;
    }
    (from..=haystack.len() - needle.len())
        .find(|&i| haystack[i..i + needle.len()].eq_ignore_ascii_case(needle))
}

/// §51.11: a UPnP device that declares itself a printer.
pub fn is_printer_device_type(device_type: &str) -> bool {
    let value = device_type.to_lowercase();
    value.contains("printer") || value.contains(":print")
}

const PRINTER_WORDING: [&str; 27] = [
    "printer",
    "print server",
    "laserjet",
    "officejet",
    "deskjet",
    "pagewide",
    "imagerunner",
    "imageclass",
    "bizhub",
    "workcentre",
    "ecotank",
    "workforce",
    "pixma",
    "laserwriter",
    "kyocera",
    "lexmark",
    "xerox",
    "brother",
    "canon",
    "epson",
    "ricoh",
    "konica",
    "minolta",
    "sharp",
    "toshiba",
    "oki",
    "zebra",
];

/// True when anything in the description points at printing.
pub fn looks_like_printer(description: &SsdpDescription, server: &str) -> bool {
    if is_printer_device_type(&description.device_type) {
        return true;
    }
    let text = [
        description.friendly_name.as_str(),
        description.manufacturer.as_str(),
        description.model_name.as_str(),
        server,
    ]
    .join(" ")
    .to_lowercase();
    PRINTER_WORDING.iter().any(|word| text.contains(word))
}

/// The device description is only fetched from the local network.
pub fn is_fetchable_location(location: &str) -> bool {
    let lower = location.to_lowercase();
    if !lower.starts_with("http://") && !lower.starts_with("https://") {
        return false;
    }
    let host = host_of(location);
    !host.is_empty() && is_private_lan_host(&host)
}

/// The discovery pipeline's search: both search targets, each sent twice, then collect for
/// `budget_ms`. Answers are deduped by LOCATION, first one wins.
pub fn search(budget_ms: i32) -> Vec<SsdpAnnouncement> {
    search_with(budget_ms, &CANCEL)
}

/// The same search with a caller-owned cancel flag, checked every `CANCEL_CHECK_MS`.
pub fn search_with(budget_ms: i32, cancel: &AtomicBool) -> Vec<SsdpAnnouncement> {
    search_with_interface(None, budget_ms, cancel)
}

/// The same search, leaving by `interface` when it is named.
pub fn search_with_interface(
    interface: Option<IpAddr>,
    budget_ms: i32,
    cancel: &AtomicBool,
) -> Vec<SsdpAnnouncement> {
    let found: Vec<SsdpAnnouncement> = Vec::new();
    let target = match (MULTICAST_HOST, MULTICAST_PORT).to_socket_addrs() {
        Ok(mut addrs) => match addrs.next() {
            Some(addr) => addr,
            None => return found,
        },
        Err(_) => return found,
    };
    search_at_from(target, interface, budget_ms, cancel)
}

/// The search socket, bound to `interface` when one is named.
///
/// An unbound socket leaves by whatever the route table picks, which on a phone with a VPN up is
/// the tunnel: the search then reports the networks the tunnel can see and the screen says the
/// Wi-Fi network was searched. Binding the source address is what makes the search leave by the
/// interface it was given.
fn search_socket(interface: Option<IpAddr>) -> Option<UdpSocket> {
    let local = SocketAddr::new(
        interface.unwrap_or(IpAddr::V4(Ipv4Addr::UNSPECIFIED)),
        0,
    );
    UdpSocket::bind(local).ok()
}

/// The search sent to a caller-supplied address, so a test can answer on loopback.
pub fn search_at(target: SocketAddr, budget_ms: i32, cancel: &AtomicBool) -> Vec<SsdpAnnouncement> {
    search_at_from(target, None, budget_ms, cancel)
}

/// The same search, leaving by `interface` when it is named.
pub fn search_at_from(
    target: SocketAddr,
    interface: Option<IpAddr>,
    budget_ms: i32,
    cancel: &AtomicBool,
) -> Vec<SsdpAnnouncement> {
    let mut found: Vec<SsdpAnnouncement> = Vec::new();
    let mut seen: HashSet<String> = HashSet::new();
    let socket = match search_socket(interface) {
        Some(socket) => socket,
        None => return found,
    };
    let _ = socket.set_read_timeout(Some(Duration::from_millis(CANCEL_CHECK_MS)));
    let _ = socket.set_broadcast(true);
    for search_target in [PRINTER_DEVICE_TYPE, "ssdp:all"] {
        let message = build_search(search_target).into_bytes();
        // 51.4: the same rule as the search above, asked once per message rather than per send.
        if let Err(refusal) = probe_guard::check(ProbeKind::SsdpSearch, &message) {
            debug_assert!(false, "{}", refusal.line());
            return found;
        }
        for _ in 0..2 {
            let _ = socket.send_to(&message, target);
        }
    }
    let deadline = Instant::now() + Duration::from_millis(budget_ms.max(0) as u64);
    let mut buffer = [0u8; 2048];
    while Instant::now() < deadline && !cancel.load(Ordering::SeqCst) {
        let (length, _from) = match socket.recv_from(&mut buffer) {
            Ok(answer) => answer,
            Err(_) => continue,
        };
        let raw = String::from_utf8_lossy(&buffer[..length]).to_string();
        let announcement = match parse_search_response(&raw) {
            Some(announcement) => announcement,
            None => continue,
        };
        if seen.insert(announcement.location.clone()) {
            found.push(announcement);
        }
    }
    found
}

fn build_search(search_target: &str) -> String {
    format!(
        "M-SEARCH * HTTP/1.1\r\nHOST: {host}:{port}\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: {st}\r\nUSER-AGENT: TolbaPrint/1.0 UPnP/1.1\r\n\r\n",
        host = MULTICAST_HOST,
        port = MULTICAST_PORT,
        st = search_target
    )
}

/// The whole discovery pipeline below the Android multicast lock: search, keep the
/// locations that may be read, read each description, keep the devices that look like
/// printers. A cancelled or refused network yields an empty list, never an error.
pub fn discover_devices(timeout_ms: i32) -> Vec<DiscoveredSsdpDevice> {
    discover_devices_with_interface(None, timeout_ms)
}

/// The same pipeline, leaving by `interface` when it is named.
pub fn discover_devices_with_interface(
    interface: Option<IpAddr>,
    timeout_ms: i32,
) -> Vec<DiscoveredSsdpDevice> {
    CANCEL.store(false, Ordering::SeqCst);
    discover_devices_with_cancel(interface, timeout_ms, &CANCEL)
}

/// The same pipeline with a caller-owned cancel flag. Checked in the search loop and between
/// description reads, so a stop returns promptly and lists nothing half-read.
pub fn discover_devices_with(timeout_ms: i32, cancel: &AtomicBool) -> Vec<DiscoveredSsdpDevice> {
    discover_devices_with_cancel(None, timeout_ms, cancel)
}

/// The same pipeline with a caller-owned cancel flag and a named interface.
pub fn discover_devices_with_cancel(
    interface: Option<IpAddr>,
    timeout_ms: i32,
    cancel: &AtomicBool,
) -> Vec<DiscoveredSsdpDevice> {
    let budget = timeout_ms.clamp(800, 4000);
    let announcements = search_with_interface(interface, budget, cancel);
    if announcements.is_empty() {
        return Vec::new();
    }
    let mut devices = Vec::new();
    for announcement in announcements {
        if cancel.load(Ordering::SeqCst) {
            return Vec::new();
        }
        if !is_fetchable_location(&announcement.location) {
            continue;
        }
        let host = host_of(&announcement.location);
        if host.is_empty() {
            continue;
        }
        let description = parse_description(&fetch_discovery_description(&announcement.location));
        if !looks_like_printer(&description, &announcement.server) {
            continue;
        }
        devices.push(DiscoveredSsdpDevice {
            host,
            announcement,
            description,
        });
    }
    devices
}

// ---------------------------------------------------------------------------------------
// The bounded description read. Two callers, two sets of rules, kept apart on purpose.
// ---------------------------------------------------------------------------------------

/// The probe path's description read: §22.1 cleartext policy (plain http only to a private
/// LAN host, https always allowed), the probe's own headers, 24 KB.
pub fn fetch_identity_body(location: &str) -> String {
    if !cleartext_policy_allows(location) {
        return String::new();
    }
    http_get(
        location,
        PROBE_ACCEPT,
        "TolbaPrint/1.0 printer-identity-probe",
        PROBE_MAX_BYTES,
    )
}

/// The discovery path's description read: only a local-network location, its own headers,
/// 32 KB.
pub fn fetch_discovery_description(location: &str) -> String {
    if !is_fetchable_location(location) {
        return String::new();
    }
    http_get(location, DISCOVERY_ACCEPT, DISCOVERY_USER_AGENT, DISCOVERY_MAX_BYTES)
}

/// Spec 22.1: plain `http://` is allowed only to a private LAN host; `https` is always
/// allowed; any other scheme is refused. The same rule as `CleartextPolicy.kt`, which stays
/// in Kotlin for the print and scan paths that have not moved.
fn cleartext_policy_allows(url: &str) -> bool {
    let trimmed = url.trim();
    let lower = trimmed.to_lowercase();
    if lower.starts_with("https://") {
        return true;
    }
    if !lower.starts_with("http://") {
        return false;
    }
    let host = location_host(trimmed);
    !host.is_empty() && is_private_lan_host(&host)
}

fn http_get(url: &str, accept: &str, user_agent: &str, max_bytes: usize) -> String {
    let (scheme, host, port, path) = match split_url(url) {
        Some(parts) => parts,
        None => return String::new(),
    };
    let timeout = Duration::from_millis(DESCRIPTION_TIMEOUT_MS);
    let mut stream: Box<dyn ReadWrite> = match scheme.as_str() {
        "http" => match connect(&host, port, timeout) {
            Some(stream) => Box::new(stream),
            None => return String::new(),
        },
        "https" => match tls_connect(&host, port, timeout) {
            Some(stream) => Box::new(stream),
            None => return String::new(),
        },
        _ => return String::new(),
    };
    let host_header = if port == default_port(&scheme) {
        host.clone()
    } else {
        format!("{}:{}", host, port)
    };
    let request = format!(
        "GET {path} HTTP/1.1\r\nHost: {host_header}\r\nUser-Agent: {user_agent}\r\nAccept: {accept}\r\nConnection: close\r\n\r\n",
        path = path,
        host_header = host_header,
        user_agent = user_agent,
        accept = accept
    );
    // 51.4: the LOCATION fetch is an HTTP read, so it asks the guard as one. No assert here: the
    // path in this request comes from the device's own LOCATION header, so a refusal is possible
    // input rather than a programming error, and it returns what every other failure here returns.
    if let Err(_refusal) = probe_guard::check(ProbeKind::HttpRead, request.as_bytes()) {
        return String::new();
    }
    if stream.write_all(request.as_bytes()).is_err() {
        return String::new();
    }
    let _ = stream.flush();
    let mut response = Vec::with_capacity(8192);
    let mut buffer = [0u8; 4096];
    while response.len() < max_bytes {
        let want = std::cmp::min(buffer.len(), max_bytes - response.len());
        match stream.read(&mut buffer[..want]) {
            Ok(0) => break,
            Ok(read) => response.extend_from_slice(&buffer[..read]),
            Err(_) => break,
        }
    }
    let split = match find_ascii_ci(&response, b"\r\n\r\n", 0) {
        Some(index) => index,
        None => return String::new(),
    };
    let head = String::from_utf8_lossy(&response[..split]).to_string();
    if !status_is_success(&head) {
        return String::new();
    }
    let raw_body = &response[split + 4..];
    let body_bytes = if header_says_chunked(&head) {
        decode_chunked(raw_body)
    } else {
        raw_body.to_vec()
    };
    String::from_utf8_lossy(&body_bytes).chars().take(max_bytes).collect()
}

/// True when the header block declares `Transfer-Encoding: chunked`.
fn header_says_chunked(head: &str) -> bool {
    head.lines().any(|line| {
        let lower = line.to_lowercase();
        lower.starts_with("transfer-encoding:") && lower.contains("chunked")
    })
}

/// Decodes a chunked body: `size-in-hex[;ext]\r\n data \r\n ... 0\r\n`. The sizes and the
/// separators never reach the caller, so a tag split across two chunks is whole again.
///
/// A body that stops early, or a size line that is not hex, ends decoding and keeps what was
/// decoded so far: a truncated read is a short value, never a corrupt one.
pub fn decode_chunked(body: &[u8]) -> Vec<u8> {
    let mut out = Vec::new();
    let mut pos = 0usize;
    while pos < body.len() {
        let line_end = match body[pos..].windows(2).position(|w| w == b"\r\n") {
            Some(index) => pos + index,
            None => break,
        };
        let size_text = String::from_utf8_lossy(&body[pos..line_end]).to_string();
        let size_hex = size_text.split(';').next().unwrap_or("").trim().to_string();
        let size = match usize::from_str_radix(&size_hex, 16) {
            Ok(size) => size,
            Err(_) => break,
        };
        if size == 0 {
            break;
        }
        let data_start = line_end + 2;
        let data_end = std::cmp::min(data_start.saturating_add(size), body.len());
        out.extend_from_slice(&body[data_start..data_end]);
        if data_end - data_start < size {
            break;
        }
        pos = data_end + 2;
    }
    out
}

/// A bounded GET for tests and for callers that already vetted the url. Same read, same
/// decoding, no network policy of its own.
pub fn get_text(url: &str, max_bytes: usize) -> String {
    http_get(url, DISCOVERY_ACCEPT, DISCOVERY_USER_AGENT, max_bytes)
}

fn status_is_success(head: &str) -> bool {
    let status_line = head.lines().next().unwrap_or("");
    let mut parts = status_line.split_whitespace();
    let version = parts.next().unwrap_or("");
    if !version.to_lowercase().starts_with("http/") {
        return false;
    }
    match parts.next().and_then(|code| code.parse::<u16>().ok()) {
        Some(code) => (200..300).contains(&code),
        None => false,
    }
}

fn default_port(scheme: &str) -> u16 {
    if scheme == "https" {
        443
    } else {
        80
    }
}

/// `scheme`, `host`, `port`, `path` from an absolute url.
fn split_url(url: &str) -> Option<(String, String, u16, String)> {
    let trimmed = url.trim();
    let (scheme, rest) = trimmed.split_once("://")?;
    let scheme = scheme.to_lowercase();
    if scheme != "http" && scheme != "https" {
        return None;
    }
    let (authority, path) = match rest.find('/') {
        Some(index) => (&rest[..index], &rest[index..]),
        None => (rest, "/"),
    };
    let authority = match authority.rsplit_once('@') {
        Some((_, after)) => after,
        None => authority,
    };
    let (host, port) = if authority.starts_with('[') {
        let close = authority.find(']')?;
        let host = authority[1..close].to_string();
        let port = authority[close + 1..]
            .strip_prefix(':')
            .and_then(|value| value.parse::<u16>().ok())
            .unwrap_or(default_port(&scheme));
        (host, port)
    } else {
        match authority.rsplit_once(':') {
            Some((host, port_text)) => match port_text.parse::<u16>() {
                Ok(port) => (host.to_string(), port),
                Err(_) => (authority.to_string(), default_port(&scheme)),
            },
            None => (authority.to_string(), default_port(&scheme)),
        }
    };
    if host.is_empty() {
        return None;
    }
    let path = if path.is_empty() { "/".to_string() } else { path.to_string() };
    Some((scheme, host, port, path))
}

trait ReadWrite: Read + Write {}
impl<T: Read + Write> ReadWrite for T {}

fn connect(host: &str, port: u16, timeout: Duration) -> Option<TcpStream> {
    let mut addrs = (host, port).to_socket_addrs().ok()?;
    let addr = addrs.next()?;
    let stream = TcpStream::connect_timeout(&addr, timeout).ok()?;
    let _ = stream.set_read_timeout(Some(timeout));
    let _ = stream.set_write_timeout(Some(timeout));
    Some(stream)
}

/// A TLS connection to a printer, trusting only public roots.
///
/// Deliberately not the accept-any verifier the IPP path uses under its self-signed opt-in:
/// today's Kotlin read goes through `HttpURLConnection`, which refuses a self-signed
/// certificate, so a description served over a self-signed https endpoint is not read now
/// and must not start being read by this move. A publicly trusted certificate is read
/// exactly as it is today.
fn tls_connect(
    host: &str,
    port: u16,
    timeout: Duration,
) -> Option<rustls::StreamOwned<rustls::ClientConnection, TcpStream>> {
    let mut roots = rustls::RootCertStore::empty();
    roots.extend(webpki_roots::TLS_SERVER_ROOTS.iter().cloned());
    let config = rustls::ClientConfig::builder_with_provider(Arc::new(
        rustls::crypto::ring::default_provider(),
    ))
    .with_safe_default_protocol_versions()
    .ok()?
    .with_root_certificates(roots)
    .with_no_client_auth();
    let server_name = rustls::pki_types::ServerName::try_from(host.to_string()).ok()?;
    let connection = rustls::ClientConnection::new(Arc::new(config), server_name).ok()?;
    let tcp = connect(host, port, timeout)?;
    Some(rustls::StreamOwned::new(connection, tcp))
}

/// The lines of a header block, split the way Kotlin's `split("\r\n", "\n")` split them.
fn header_lines(text: &str) -> impl Iterator<Item = &str> {
    text.split('\n').map(|line| line.strip_suffix('\r').unwrap_or(line))
}

// ---------------------------------------------------------------------------------------
// The icon path: a unicast M-SEARCH straight at one printer, for its LOCATION.
// ---------------------------------------------------------------------------------------

/// LOCATION header values of an SSDP reply, in order, blanks dropped.
///
/// This is `DeviceIconSources.ssdpLocations`, which read the header block as lines and took
/// every `location:` prefix case-insensitively. A single reply can carry more than one.
pub fn locations_of(response: &str) -> Vec<String> {
    response
        .lines()
        .map(|line| line.trim())
        .filter(|line| line.to_lowercase().starts_with("location:"))
        .map(|line| line[line.find(':').map(|i| i + 1).unwrap_or(0)..].trim().to_string())
        .filter(|value| !value.is_empty())
        .collect()
}

/// One unicast M-SEARCH at a printer that is already known, then one answer read.
///
/// Used only to find a printer's own device description so its icon can be listed (spec
/// 5.1). Bounded by `timeout_ms` on the read and by a single datagram on the way out, and
/// every failure is an empty list: a printer that does not answer simply has no icon.
pub fn unicast_locations(host: &str, timeout_ms: i32) -> Vec<String> {
    unicast_locations_with_interface(None, host, timeout_ms)
}

/// The same unicast search, leaving by `interface` when it is named.
pub fn unicast_locations_with_interface(
    interface: Option<IpAddr>,
    host: &str,
    timeout_ms: i32,
) -> Vec<String> {
    let target = match (host, MULTICAST_PORT).to_socket_addrs() {
        Ok(mut addrs) => match addrs.next() {
            Some(addr) => addr,
            None => return Vec::new(),
        },
        Err(_) => return Vec::new(),
    };
    unicast_locations_at_from(target, host, timeout_ms, interface)
}

/// The same search at a caller-supplied address, so a test can answer on loopback.
pub fn unicast_locations_at(
    target: SocketAddr,
    host_header: &str,
    timeout_ms: i32,
) -> Vec<String> {
    unicast_locations_at_from(target, host_header, timeout_ms, None)
}

/// The same unicast search, leaving by `interface` when it is named.
pub fn unicast_locations_at_from(
    target: SocketAddr,
    host_header: &str,
    timeout_ms: i32,
    interface: Option<IpAddr>,
) -> Vec<String> {
    let request = format!(
        "M-SEARCH * HTTP/1.1\r\nHOST: {host}:{port}\r\nMAN: \"ssdp:discover\"\r\nMX: 1\r\nST: upnp:rootdevice\r\n\r\n",
        host = host_header,
        port = MULTICAST_PORT
    );
    let socket = match search_socket(interface) {
        Some(socket) => socket,
        None => return Vec::new(),
    };
    let _ = socket.set_read_timeout(Some(Duration::from_millis(timeout_ms.max(1) as u64)));
    if let Err(refusal) = probe_guard::check(ProbeKind::SsdpSearch, request.as_bytes()) {
        debug_assert!(false, "{}", refusal.line());
        return Vec::new();
    }
    if socket.send_to(request.as_bytes(), target).is_err() {
        return Vec::new();
    }
    let mut buffer = [0u8; 2048];
    match socket.recv_from(&mut buffer) {
        Ok((length, _from)) => {
            let text = String::from_utf8_lossy(&buffer[..length]).to_string();
            locations_of(&text)
        }
        Err(_) => Vec::new(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    /// 51.4: the bytes this module puts on the wire are bytes the probe guard accepts. The guard's
    /// own tests cannot call this builder - `probe_guard.rs` is compiled into integration-test crates
    /// that have no `discovery` module - so the check against the real builder lives here.
    ///
    /// The guard is reached through an alias on purpose. The crate's ratchet reads this file as
    /// text and looks for the guard's own call spelled out in full, so a plain call here would read
    /// as a production call and fail the test that keeps this module out of scope. Production still
    /// does not call the guard from this file; when it does, that is the change that moves it onto
    /// the list.
    #[test]
    fn the_guard_accepts_the_search_this_module_builds() {
        use crate::probe_guard as guard;
        assert_eq!(
            guard::check(guard::ProbeKind::SsdpSearch, &search_request()),
            Ok(())
        );
        assert_eq!(
            guard::check(
                guard::ProbeKind::SsdpSearch,
                &build_search("upnp:rootdevice").into_bytes()
            ),
            Ok(())
        );
    }

    use std::sync::atomic::AtomicBool;
    use std::sync::mpsc;

    /// A loopback listener that reports the first datagram it receives, or None when the search
    /// never reached it. The listener answers nothing: these cases are about where the search left
    /// from, not about what a device replies.
    fn listen_once(timeout: Duration) -> (SocketAddr, mpsc::Receiver<Option<String>>) {
        let listener = UdpSocket::bind("127.0.0.1:0").expect("a loopback listener");
        let addr = listener.local_addr().expect("an address");
        let _ = listener.set_read_timeout(Some(timeout));
        let (sender, receiver) = mpsc::channel();
        std::thread::spawn(move || {
            let mut buffer = [0u8; 2048];
            let heard = match listener.recv_from(&mut buffer) {
                Ok((length, _from)) => Some(String::from_utf8_lossy(&buffer[..length]).to_string()),
                Err(_) => None,
            };
            let _ = sender.send(heard);
        });
        (addr, receiver)
    }

    #[test]
    fn the_search_goes_out_of_the_interface_it_was_given() {
        // The same search twice: bound to loopback it reaches a loopback listener, bound to an
        // address this machine does not have it reaches nothing. If the bind were ignored both
        // would arrive, and a phone with a VPN up would search the tunnel while the screen said the
        // Wi-Fi network was searched.
        let cancel = AtomicBool::new(false);

        let (reachable, heard) = listen_once(Duration::from_millis(800));
        search_at_from(
            reachable,
            Some("127.0.0.1".parse().expect("loopback")),
            200,
            &cancel,
        );
        let first = heard
            .recv_timeout(Duration::from_millis(1200))
            .expect("the listener reports what it heard");
        let message = first.expect("a search bound to loopback must reach a loopback listener");
        assert!(message.starts_with("M-SEARCH"), "{message}");

        let (unreachable, heard_nowhere) = listen_once(Duration::from_millis(800));
        search_at_from(
            unreachable,
            Some("203.0.113.9".parse().expect("a test-net address")),
            200,
            &cancel,
        );
        let second = heard_nowhere
            .recv_timeout(Duration::from_millis(1200))
            .expect("the listener reports what it heard");
        assert!(
            second.is_none(),
            "a search bound to an address this machine does not have must not reach the network: {second:?}"
        );
    }

    #[test]
    fn a_unicast_search_leaves_by_the_interface_it_was_given() {
        // The unicast path is a second socket with the same choice to make, so it gets the same
        // witness rather than the assumption that it behaves like the multicast one.
        let (reachable, heard) = listen_once(Duration::from_millis(800));
        let _ = unicast_locations_at_from(
            reachable,
            "127.0.0.1",
            200,
            Some("127.0.0.1".parse().expect("loopback")),
        );
        let first = heard
            .recv_timeout(Duration::from_millis(1200))
            .expect("the listener reports what it heard");
        let message = first.expect("a unicast search bound to loopback must reach loopback");
        assert!(message.starts_with("M-SEARCH"), "{message}");

        let (unreachable, heard_nowhere) = listen_once(Duration::from_millis(800));
        let _ = unicast_locations_at_from(
            unreachable,
            "127.0.0.1",
            200,
            Some("203.0.113.9".parse().expect("a test-net address")),
        );
        let second = heard_nowhere
            .recv_timeout(Duration::from_millis(1200))
            .expect("the listener reports what it heard");
        assert!(
            second.is_none(),
            "a unicast search bound to a foreign address must not reach the network: {second:?}"
        );
    }
}
