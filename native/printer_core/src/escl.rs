//! eSCL / AirScan capability read: the HTTP GET and the XML parse, in the engine.
//!
//! Ported from the Kotlin `ScannerCapabilityProbe` with its decisions intact, not just its shape:
//!
//! * a scanner that answers nothing yields **no capability**, never a default one. A plan invented
//!   for a device that said nothing would go and scan something, which is the most expensive form of
//!   a made-up value in this app;
//! * `_uscan` discovery metadata alone is not scanner availability - only a real ScannerCapabilities
//!   answer is;
//! * the two-axis resolution range is built by **testing candidates**, never by doing arithmetic on
//!   min/max/step: X 100-600 step 100 and Y 150-600 step 150 share 300 and 600 only, while
//!   intersecting min, max and step arithmetically would also claim 150 and 450;
//! * candidates stop at [`MAX_PUBLISHED_DPI`], never walking `min..max`. A LAN device that publishes
//!   `Max 2000000000` used to make the old code allocate two billion integers while only reading
//!   capabilities. The clamp is a defence, not a detail: do not remove it without reading this.

use regex::Regex;
use serde::{Deserialize, Serialize};
use std::io::{Read, Write};
use std::net::{TcpStream, ToSocketAddrs};
use std::time::Duration;

/// A published resolution range that shares no value between the two axes.
pub const RANGE_NONE: &str = "none";
/// The highest dpi a scanner may claim. Above this the range is not walked.
pub const MAX_PUBLISHED_DPI: i32 = 9600;

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SourceResolutions {
    pub dpi: Vec<i32>,
    /// "min-max", "min-max-step", [`RANGE_NONE`], or "" when no range is published.
    pub range: String,
}

impl SourceResolutions {
    pub fn is_empty(&self) -> bool {
        self.dpi.is_empty() && self.range.trim().is_empty()
    }
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct EsclCapabilities {
    pub available: bool,
    pub protocol: String,
    pub source_url: String,
    pub resolutions_dpi: Vec<i32>,
    pub color_modes: Vec<String>,
    pub page_sizes: Vec<String>,
    pub flatbed: bool,
    pub adf: bool,
    pub duplex: bool,
    pub reason: String,
    pub color_mode_tokens: Vec<String>,
    pub supported_formats: Vec<String>,
    pub platen_max_width: i32,
    pub platen_max_height: i32,
    pub adf_max_width: i32,
    pub adf_max_height: i32,
    pub adf_duplexer: bool,
    pub feeder_capacity: i32,
    pub resolution_range: String,
    pub platen_resolutions: SourceResolutions,
    pub adf_resolutions: SourceResolutions,
    pub adf_duplex_resolutions: SourceResolutions,
}

impl EsclCapabilities {
    /// The answer for a scanner that gave nothing: not available, no protocol, no fields, and a
    /// reason saying which read failed. Never a default plan.
    pub fn unavailable(reason: &str) -> Self {
        EsclCapabilities {
            reason: reason.to_string(),
            ..EsclCapabilities::default()
        }
    }
}

fn regex_of(pattern: &str) -> Regex {
    Regex::new(pattern).expect("a capability pattern is a constant")
}

/// The first `tag` block's inner text, DOT_MATCHES_ALL, namespace prefix optional.
fn block(xml: &str, tag: &str) -> String {
    let pattern = format!(r"(?is)<(?:\w+:)?{tag}>(.*?)</(?:\w+:)?{tag}>");
    regex_of(&pattern)
        .captures(xml)
        .and_then(|captures| captures.get(1))
        .map(|matched| matched.as_str().to_string())
        .unwrap_or_default()
}

/// Every value of `tag`, trimmed, first occurrence order, duplicates dropped.
fn values(xml: &str, tag: &str) -> Vec<String> {
    let pattern = format!(r"(?is)<(?:\w+:)?{tag}>\s*([^<]+?)\s*</(?:\w+:)?{tag}>");
    let mut seen: Vec<String> = Vec::new();
    for captures in regex_of(&pattern).captures_iter(xml) {
        if let Some(value) = captures.get(1) {
            let value = value.as_str().trim().to_string();
            if !seen.contains(&value) {
                seen.push(value);
            }
        }
    }
    seen
}

fn int_of(xml: &str, tag: &str) -> i32 {
    values(xml, tag)
        .first()
        .and_then(|value| value.trim().parse::<i32>().ok())
        .unwrap_or(0)
}

fn discrete_resolutions(block: &str) -> Vec<i32> {
    let pattern = r"(?is)<(?:\w+:)?(?:DiscreteResolution|Resolution)[^>]*>\s*(?:<(?:\w+:)?XResolution>)?(\d+)";
    let mut out: Vec<i32> = Vec::new();
    for captures in regex_of(pattern).captures_iter(block) {
        if let Some(value) = captures.get(1).and_then(|m| m.as_str().parse::<i32>().ok()) {
            if !out.contains(&value) {
                out.push(value);
            }
        }
    }
    out.sort_unstable();
    out
}

#[derive(Debug, Clone, Copy)]
struct AxisRange {
    min: i32,
    max: i32,
    step: i32,
}

impl AxisRange {
    fn offers(&self, value: i32) -> bool {
        value >= self.min && value <= self.max && self.step > 0 && (value - self.min) % self.step == 0
    }
}

fn axis_range(text: &str, element: &str) -> Option<AxisRange> {
    let pattern = format!(r"(?is)<(?:\w+:)?{element}[^>]*>(.*?)</(?:\w+:)?{element}>");
    let body = regex_of(&pattern)
        .captures(text)
        .and_then(|captures| captures.get(1))
        .map(|matched| matched.as_str().to_string())?;
    let min = int_of(&body, "Min");
    let max = int_of(&body, "Max");
    if min <= 0 || max <= 0 {
        return None;
    }
    let step = match int_of(&body, "Step") {
        step if step > 0 => step,
        _ => 1,
    };
    Some(AxisRange { min, max, step })
}

/// The values both axes offer, by testing candidates. `None` when neither axis publishes a range.
fn offered_values(block: &str) -> Option<Vec<i32>> {
    let x = axis_range(block, "XResolutionRange");
    let y = axis_range(block, "YResolutionRange");
    if x.is_none() && y.is_none() {
        return None;
    }
    let (driver, other) = match (x, y) {
        (Some(x), Some(y)) => {
            if y.step > x.step {
                (y, Some(x))
            } else {
                (x, Some(y))
            }
        }
        (Some(x), None) => (x, None),
        (None, Some(y)) => (y, None),
        (None, None) => return None,
    };
    if driver.step <= 0 {
        return None;
    }
    let high = driver.max.min(MAX_PUBLISHED_DPI);
    let mut out = Vec::new();
    let mut value = driver.min;
    while value <= high {
        if other.map(|axis| axis.offers(value)).unwrap_or(true) {
            out.push(value);
        }
        value += driver.step;
    }
    Some(out)
}

/// "min-max" or "min-max-step". The blank answer is a guard, not a path: the intersection of two
/// progressions is itself a progression.
fn render_range(values: &[i32]) -> String {
    if values.is_empty() {
        return String::new();
    }
    if values.len() == 1 {
        return format!("{}-{}", values[0], values[0]);
    }
    let step = values[1] - values[0];
    if step <= 0 || values.windows(2).any(|pair| pair[1] - pair[0] != step) {
        return String::new();
    }
    if step == 1 {
        format!("{}-{}", values[0], values[values.len() - 1])
    } else {
        format!("{}-{}-{}", values[0], values[values.len() - 1], step)
    }
}

fn source_resolutions(block: &str) -> SourceResolutions {
    if block.trim().is_empty() {
        return SourceResolutions::default();
    }
    let discrete = discrete_resolutions(block);
    match offered_values(block) {
        None => SourceResolutions { dpi: discrete, range: String::new() },
        Some(offered) if offered.is_empty() => {
            SourceResolutions { dpi: discrete, range: RANGE_NONE.to_string() }
        }
        Some(offered) => SourceResolutions { dpi: discrete, range: render_range(&offered) },
    }
}

/// The document-wide range, for a scanner that publishes no per-source resolutions.
fn document_resolutions(text: &str) -> SourceResolutions {
    match offered_values(text) {
        None => SourceResolutions::default(),
        Some(offered) if offered.is_empty() => {
            SourceResolutions { dpi: Vec::new(), range: RANGE_NONE.to_string() }
        }
        Some(offered) => SourceResolutions { dpi: Vec::new(), range: render_range(&offered) },
    }
}

/// The ADF's capability block. Simplex first: a duplexer publishes both.
fn adf_block(text: &str) -> String {
    let simplex = block(text, "AdfSimplexInputCaps");
    if simplex.is_empty() {
        block(text, "AdfInputCaps")
    } else {
        simplex
    }
}

fn contains_ignore_case(haystack: &str, needle: &str) -> bool {
    haystack.to_lowercase().contains(&needle.to_lowercase())
}

/// Parses a ScannerCapabilities answer. An empty answer is `EMPTY_RESPONSE`, not an available
/// scanner with no fields.
pub fn parse_capabilities(xml: &str, source_url: &str) -> EsclCapabilities {
    let text = xml.trim();
    if text.is_empty() {
        return EsclCapabilities::unavailable("EMPTY_RESPONSE");
    }
    let resolutions = discrete_resolutions(text);
    let modes: Vec<String> = ["BlackAndWhite", "Grayscale", "Color", "RGB", "Gray"]
        .iter()
        .filter(|mode| contains_ignore_case(text, mode))
        .map(|mode| mode.to_string())
        .collect();
    let sizes: Vec<String> = ["A4", "A5", "Letter", "Legal"]
        .iter()
        .filter(|size| contains_ignore_case(text, size))
        .map(|size| size.to_string())
        .collect();
    let adf = contains_ignore_case(text, "Adf") || contains_ignore_case(text, "Feeder");
    let flatbed = contains_ignore_case(text, "Flatbed");
    let duplex = contains_ignore_case(text, "Duplex") || contains_ignore_case(text, "TwoSided");
    let mut supported_formats = values(text, "DocumentFormat");
    for format in values(text, "DocumentFormatExt") {
        if !supported_formats.contains(&format) {
            supported_formats.push(format);
        }
    }
    let platen = block(text, "PlatenInputCaps");
    let adf_caps = block(text, "AdfSimplexInputCaps");
    let adf_duplex = block(text, "AdfDuplexInputCaps");
    let adf_duplexer = contains_ignore_case(text, "AdfDuplexInputCaps")
        || contains_ignore_case(text, "<AdfDuplex>true")
        || regex_of(r"(?is)<(?:\w+:)?AdfDuplex>\s*true").is_match(text);
    EsclCapabilities {
        available: true,
        protocol: "eSCL/AirScan".to_string(),
        source_url: source_url.to_string(),
        resolutions_dpi: resolutions,
        color_modes: modes,
        page_sizes: sizes,
        flatbed,
        adf,
        duplex,
        reason: "ScannerCapabilities response received".to_string(),
        color_mode_tokens: values(text, "ColorMode"),
        supported_formats,
        platen_max_width: int_of(&platen, "MaxWidth"),
        platen_max_height: int_of(&platen, "MaxHeight"),
        adf_max_width: int_of(&adf_caps, "MaxWidth"),
        adf_max_height: int_of(&adf_caps, "MaxHeight"),
        adf_duplexer,
        feeder_capacity: int_of(text, "FeederCapacity"),
        resolution_range: document_resolutions(text).range,
        platen_resolutions: source_resolutions(&platen),
        adf_resolutions: source_resolutions(&adf_block(text)),
        adf_duplex_resolutions: source_resolutions(&adf_duplex),
    }
}

/// Reads one ScannerCapabilities URL. Returns the capability answer, or an unavailable result whose
/// reason names what went wrong - never a partially filled capability.
pub fn read_capabilities(host: &str, port: i32, timeout: Duration) -> EsclCapabilities {
    let host = host.trim();
    if host.is_empty() {
        return EsclCapabilities::unavailable("HOST_MISSING");
    }
    let port = port.clamp(1, 65535);
    let url = format!("http://{host}:{port}/eSCL/ScannerCapabilities");
    let timeout = timeout.clamp(Duration::from_millis(250), Duration::from_secs(10));
    match http_get(&host.to_string(), port as u16, "/eSCL/ScannerCapabilities", timeout) {
        Ok((status, body)) if (200..300).contains(&status) => parse_capabilities(&body, &url),
        Ok((status, _)) => EsclCapabilities::unavailable(&format!("HTTP_{status}")),
        Err(error) => EsclCapabilities::unavailable(&error),
    }
}

/// Tries the given ports in order and answers the first real capability answer. A scanner is not
/// "available" because its discovery record exists: only a 2xx capability answer makes it available.
pub fn probe_first(host: &str, ports: &[i32], timeout: Duration) -> EsclCapabilities {
    let mut last = EsclCapabilities::unavailable("HOST_MISSING");
    let mut tried: Vec<i32> = Vec::new();
    for port in ports.iter().copied().filter(|port| (1..=65535).contains(port)) {
        if tried.contains(&port) {
            continue;
        }
        tried.push(port);
        let capabilities = read_capabilities(host, port, timeout);
        if capabilities.available {
            return capabilities;
        }
        last = capabilities;
    }
    last
}

/// What one scan job asks the device for. The settings document is built from this, so the caller
/// never assembles XML.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ScanJobRequest {
    pub resolution_dpi: i32,
    pub color_mode: String,
    pub paper_size: String,
    pub use_adf: bool,
}

impl Default for ScanJobRequest {
    fn default() -> Self {
        ScanJobRequest {
            resolution_dpi: 300,
            color_mode: "RGB24".to_string(),
            paper_size: "A4".to_string(),
            use_adf: false,
        }
    }
}

impl ScanJobRequest {
    /// The eSCL ScanSettings document, byte for byte the one the Kotlin transport wrote, so a device
    /// that accepted that document accepts this one.
    pub fn scan_settings_xml(&self) -> String {
        format!(
            "<scan:ScanSettings xmlns:scan=\"http://schemas.hp.com/imaging/escl/2011/05/03\">\n  \
<scan:Intent>Document</scan:Intent>\n  <scan:ScanRegion>\n    \
<scan:Height>3508</scan:Height><scan:Width>2480</scan:Width>\n    \
<scan:ContentRegionUnits>ThreeHundredthsOfInches</scan:ContentRegionUnits>\n  </scan:ScanRegion>\n  \
<scan:DocumentFormat>application/pdf</scan:DocumentFormat>\n  \
<scan:InputSource>{source}</scan:InputSource>\n  \
<scan:XResolution>{dpi}</scan:XResolution><scan:YResolution>{dpi}</scan:YResolution>\n  \
<scan:ColorMode>{color}</scan:ColorMode><scan:MediaSize>{size}</scan:MediaSize>\n\
</scan:ScanSettings>",
            source = if self.use_adf { "Feeder" } else { "Platen" },
            dpi = self.resolution_dpi,
            color = self.color_mode,
            size = self.paper_size,
        )
    }
}

/// The answer of one step of a scan job.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ScanJobOutcome {
    /// The device produced the document. Bytes are never empty here: a zero-byte answer is refused
    /// before it can be reported as a scan.
    Document { bytes: Vec<u8>, content_type: String },
    /// The device accepted the job and is still working on it (HTTP 409). The caller polls again.
    Processing,
    /// No document. The reason names what happened; it is never an empty document.
    Refused { reason: String },
}

/// Starts a scan job and asks for its document once. `Processing` means the device is working and the
/// caller should ask again; nothing is reported complete without bytes.
pub fn run_scan_job(
    host: &str,
    port: i32,
    request: &ScanJobRequest,
    timeout: Duration,
) -> ScanJobOutcome {
    let host = host.trim();
    if host.is_empty() {
        return ScanJobOutcome::Refused { reason: "HOST_MISSING".to_string() };
    }
    let port = port.clamp(1, 65535);
    let timeout = timeout.clamp(Duration::from_millis(500), Duration::from_secs(30));
    let settings = request.scan_settings_xml();
    let created = http_request(
        "POST",
        host,
        port as u16,
        "/eSCL/ScanJobs",
        Some(("application/xml; charset=utf-8", settings.as_bytes())),
        timeout,
    );
    let created = match created {
        Ok(response) => response,
        Err(error) => return ScanJobOutcome::Refused { reason: error },
    };
    if !(200..300).contains(&created.status) {
        return ScanJobOutcome::Refused { reason: format!("HTTP_{}", created.status) };
    }
    let location = created
        .header("location")
        .unwrap_or_else(|| "/eSCL/ScanJobs".to_string());
    let document_path = next_document_path(&location);
    let fetched = match http_request("GET", host, port as u16, &document_path, None, timeout) {
        Ok(response) => response,
        Err(error) => return ScanJobOutcome::Refused { reason: error },
    };
    match fetched.status {
        200..=299 => {
            if fetched.body.is_empty() {
                ScanJobOutcome::Refused { reason: "EMPTY_DOCUMENT".to_string() }
            } else {
                let content_type = fetched.header("content-type").unwrap_or_default();
                ScanJobOutcome::Document { bytes: fetched.body, content_type }
            }
        }
        409 => ScanJobOutcome::Processing,
        status => ScanJobOutcome::Refused { reason: format!("HTTP_{status}") },
    }
}

/// Starts a job and asks for its document until the device answers or the deadline passes. A device
/// that never finishes is `TIMEOUT`, never a scan with no pages.
pub fn run_scan_job_until_document(
    host: &str,
    port: i32,
    request: &ScanJobRequest,
    timeout: Duration,
    poll_interval: Duration,
    deadline: Duration,
) -> ScanJobOutcome {
    let started = std::time::Instant::now();
    loop {
        let outcome = run_scan_job(host, port, request, timeout);
        match outcome {
            ScanJobOutcome::Processing => {
                if started.elapsed() + poll_interval > deadline {
                    return ScanJobOutcome::Refused { reason: "TIMEOUT".to_string() };
                }
                std::thread::sleep(poll_interval);
            }
            other => return other,
        }
    }
}

/// The next-document path from a Location header: an absolute URL is reduced to its path, and a path
/// is given the standard suffix when the device named only the job.
pub fn next_document_path(location: &str) -> String {
    let trimmed = location.trim();
    let path = match trimmed.find("://") {
        Some(index) => match trimmed[index + 3..].find('/') {
            Some(slash) => trimmed[index + 3 + slash..].to_string(),
            None => "/".to_string(),
        },
        None if trimmed.starts_with('/') => trimmed.to_string(),
        None => format!("/{trimmed}"),
    };
    if path == "/" || path == "/eSCL/ScanJobs" {
        return format!("{}/NextDocument", path.trim_end_matches('/'));
    }
    path
}

struct HttpResponse {
    status: u16,
    headers: Vec<(String, String)>,
    body: Vec<u8>,
}

impl HttpResponse {
    fn header(&self, name: &str) -> Option<String> {
        self.headers
            .iter()
            .find(|(key, _)| key.eq_ignore_ascii_case(name))
            .map(|(_, value)| value.clone())
    }
}

/// One HTTP request, the smallest that does this job: no redirects, `Connection: close`, body bounded
/// by Content-Length when present and by a 4 MB cap otherwise.
fn http_request(
    method: &str,
    host: &str,
    port: u16,
    path: &str,
    body: Option<(&str, &[u8])>,
    timeout: Duration,
) -> Result<HttpResponse, String> {
    let address = (host, port)
        .to_socket_addrs()
        .map_err(|error| format!("resolve failed ({error})"))?
        .next()
        .ok_or_else(|| "host did not resolve".to_string())?;
    let mut stream = TcpStream::connect_timeout(&address, timeout)
        .map_err(|error| format!("connect failed ({error})"))?;
    let _ = stream.set_read_timeout(Some(timeout));
    let _ = stream.set_write_timeout(Some(timeout));
    let mut request = format!(
        "{method} {path} HTTP/1.1\r\nHost: {host}:{port}\r\nAccept: application/xml,text/xml,application/pdf,image/jpeg,image/png,application/octet-stream\r\nConnection: close\r\n"
    );
    if let Some((content_type, payload)) = body {
        request.push_str(&format!(
            "Content-Type: {content_type}\r\nContent-Length: {}\r\n",
            payload.len()
        ));
    }
    request.push_str("\r\n");
    stream
        .write_all(request.as_bytes())
        .map_err(|error| format!("write failed ({error})"))?;
    if let Some((_, payload)) = body {
        stream
            .write_all(payload)
            .map_err(|error| format!("write failed ({error})"))?;
    }
    let _ = stream.flush();
    let mut raw: Vec<u8> = Vec::new();
    let mut buffer = [0u8; 8192];
    loop {
        match stream.read(&mut buffer) {
            Ok(0) => break,
            Ok(size) => {
                raw.extend_from_slice(&buffer[..size]);
                if raw.len() > 4 * 1024 * 1024 {
                    break;
                }
            }
            Err(_) => break,
        }
    }
    let split = raw
        .windows(4)
        .position(|window| window == b"\r\n\r\n")
        .ok_or_else(|| "NO_HTTP_RESPONSE".to_string())?;
    let head = String::from_utf8_lossy(&raw[..split]).to_string();
    let body_bytes = raw[split + 4..].to_vec();
    let mut lines = head.lines();
    let status = lines
        .next()
        .and_then(|line| line.split_whitespace().nth(1))
        .and_then(|code| code.parse::<u16>().ok())
        .ok_or_else(|| "NO_HTTP_STATUS".to_string())?;
    let headers: Vec<(String, String)> = lines
        .filter_map(|line| {
            let (key, value) = line.split_once(':')?;
            Some((key.trim().to_string(), value.trim().to_string()))
        })
        .collect();
    let content_length = headers
        .iter()
        .find(|(key, _)| key.eq_ignore_ascii_case("content-length"))
        .and_then(|(_, value)| value.parse::<usize>().ok());
    let body_bytes = match content_length {
        Some(length) if length <= body_bytes.len() => body_bytes[..length].to_vec(),
        _ => body_bytes,
    };
    Ok(HttpResponse { status, headers, body: body_bytes })
}

/// The capability read's GET, on top of the one HTTP implementation below.
fn http_get(host: &str, port: u16, path: &str, timeout: Duration) -> Result<(u16, String), String> {
    let response = http_request("GET", host, port, path, None, timeout)?;
    Ok((response.status, String::from_utf8_lossy(&response.body).to_string()))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::net::TcpListener;
    use std::thread;

    fn serve_once(response: &'static str) -> u16 {
        let listener = TcpListener::bind("127.0.0.1:0").expect("listener");
        let port = listener.local_addr().expect("address").port();
        thread::spawn(move || {
            if let Ok((mut stream, _)) = listener.accept() {
                let mut buffer = [0u8; 1024];
                let _ = stream.read(&mut buffer);
                let _ = stream.write_all(response.as_bytes());
                let _ = stream.flush();
            }
        });
        port
    }

    pub(super) const FULL: &str = "<?xml version=\"1.0\"?><scan:ScanCapabilities xmlns:scan=\"http://schemas.hp.com/imaging/escl/2011/05/03\">\
<scan:ScannerCapabilities>\
<scan:Platen><scan:PlatenInputCaps><scan:MinWidth>0</scan:MinWidth><scan:MaxWidth>2550</scan:MaxWidth><scan:MaxHeight>3508</scan:MaxHeight>\
<scan:SettingProfiles><scan:SettingProfile><scan:SupportedResolutions>\
<scan:DiscreteResolutions><scan:DiscreteResolution><scan:XResolution>300</scan:XResolution><scan:YResolution>300</scan:YResolution></scan:DiscreteResolution>\
<scan:DiscreteResolution><scan:XResolution>600</scan:XResolution><scan:YResolution>600</scan:YResolution></scan:DiscreteResolution>\
</scan:DiscreteResolutions></scan:SupportedResolutions>\
<scan:ColorModes><scan:ColorMode>RGB24</scan:ColorMode><scan:ColorMode>Grayscale8</scan:ColorMode></scan:ColorModes>\
<scan:DocumentFormats><scan:DocumentFormatExt>image/jpeg</scan:DocumentFormatExt><scan:DocumentFormatExt>application/pdf</scan:DocumentFormatExt></scan:DocumentFormats>\
<scan:SupportedMediaTypes><scan:SupportedMediaType>image/jpeg</scan:SupportedMediaType></scan:SupportedMediaTypes>\
</scan:SettingProfile></scan:SettingProfiles>\
</scan:PlatenInputCaps></scan:Platen>\
<scan:Adf><scan:AdfSimplexInputCaps><scan:MaxWidth>2550</scan:MaxWidth><scan:MaxHeight>4200</scan:MaxHeight>\
<scan:FeederCapacity>50</scan:FeederCapacity><scan:ColorModes><scan:ColorMode>Grayscale8</scan:ColorMode></scan:ColorModes></scan:AdfSimplexInputCaps>\
<scan:AdfDuplexInputCaps><scan:MaxWidth>2550</scan:MaxWidth></scan:AdfDuplexInputCaps></scan:Adf>\
</scan:ScannerCapabilities></scan:ScanCapabilities>";

    /// A server that answers a fixed sequence of responses, one per connection, in order.
    fn serve_sequence(responses: Vec<String>) -> u16 {
        let listener = TcpListener::bind("127.0.0.1:0").expect("listener");
        let port = listener.local_addr().expect("address").port();
        thread::spawn(move || {
            for response in responses {
                if let Ok((mut stream, _)) = listener.accept() {
                    let mut buffer = [0u8; 4096];
                    let _ = stream.read(&mut buffer);
                    let _ = stream.write_all(response.as_bytes());
                    let _ = stream.flush();
                }
            }
        });
        port
    }

    fn created_with_location(location: &str) -> String {
        format!("HTTP/1.1 201 Created\r\nLocation: {location}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
    }

    fn document_response(content_type: &str, body: &[u8]) -> String {
        let mut response = format!(
            "HTTP/1.1 200 OK\r\nContent-Type: {content_type}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
            body.len()
        )
        .into_bytes();
        response.extend_from_slice(body);
        String::from_utf8_lossy(&response).to_string()
    }

    #[test]
    fn a_scan_job_returns_the_document_the_device_produced() {
        let pdf = b"%PDF-1.4 fake scan body".to_vec();
        let port = serve_sequence(vec![
            created_with_location("/eSCL/ScanJobs/7/NextDocument"),
            document_response("application/pdf", &pdf),
        ]);
        let outcome = run_scan_job("127.0.0.1", port as i32, &ScanJobRequest::default(), Duration::from_secs(2));
        match outcome {
            ScanJobOutcome::Document { bytes, content_type } => {
                assert_eq!(bytes, pdf);
                assert_eq!(content_type, "application/pdf");
            }
            other => panic!("expected the document, got {other:?}"),
        }
    }

    #[test]
    fn a_device_still_working_answers_processing_and_never_a_scan() {
        let port = serve_sequence(vec![
            created_with_location("/eSCL/ScanJobs/7/NextDocument"),
            "HTTP/1.1 409 Conflict\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".to_string(),
        ]);
        let outcome = run_scan_job("127.0.0.1", port as i32, &ScanJobRequest::default(), Duration::from_secs(2));
        assert_eq!(outcome, ScanJobOutcome::Processing);
    }

    #[test]
    fn a_zero_byte_document_is_refused_and_not_reported_complete() {
        let port = serve_sequence(vec![
            created_with_location("/eSCL/ScanJobs/7/NextDocument"),
            document_response("application/pdf", b""),
        ]);
        let outcome = run_scan_job("127.0.0.1", port as i32, &ScanJobRequest::default(), Duration::from_secs(2));
        assert_eq!(outcome, ScanJobOutcome::Refused { reason: "EMPTY_DOCUMENT".to_string() });
    }

    #[test]
    fn a_device_that_never_finishes_times_out_instead_of_reporting_a_scan() {
        let responses: Vec<String> = (0..40)
            .flat_map(|_| {
                [
                    created_with_location("/eSCL/ScanJobs/7/NextDocument"),
                    "HTTP/1.1 409 Conflict\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".to_string(),
                ]
            })
            .collect();
        let port = serve_sequence(responses);
        let outcome = run_scan_job_until_document(
            "127.0.0.1",
            port as i32,
            &ScanJobRequest::default(),
            Duration::from_secs(2),
            Duration::from_millis(20),
            Duration::from_millis(150),
        );
        assert_eq!(outcome, ScanJobOutcome::Refused { reason: "TIMEOUT".to_string() });
    }

    #[test]
    fn a_refused_job_names_the_status_and_produces_no_document() {
        let port = serve_sequence(vec![
            "HTTP/1.1 500 Internal Server Error\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".to_string(),
        ]);
        let outcome = run_scan_job("127.0.0.1", port as i32, &ScanJobRequest::default(), Duration::from_secs(2));
        assert_eq!(outcome, ScanJobOutcome::Refused { reason: "HTTP_500".to_string() });
    }

    #[test]
    fn the_next_document_path_comes_from_the_location_header() {
        assert_eq!(
            next_document_path("http://10.0.0.5:80/eSCL/ScanJobs/7/NextDocument"),
            "/eSCL/ScanJobs/7/NextDocument"
        );
        assert_eq!(next_document_path("/eSCL/ScanJobs/7/NextDocument"), "/eSCL/ScanJobs/7/NextDocument");
        // A device that names only the job gets the standard suffix rather than a GET of the job itself.
        assert_eq!(next_document_path("/eSCL/ScanJobs"), "/eSCL/ScanJobs/NextDocument");
    }

    #[test]
    fn the_settings_document_names_the_source_and_resolution_the_caller_asked_for() {
        let request = ScanJobRequest {
            resolution_dpi: 600,
            color_mode: "Grayscale8".to_string(),
            paper_size: "Letter".to_string(),
            use_adf: true,
        };
        let xml = request.scan_settings_xml();
        assert!(xml.contains("<scan:InputSource>Feeder</scan:InputSource>"), "{xml}");
        assert!(xml.contains("<scan:XResolution>600</scan:XResolution>"), "{xml}");
        assert!(xml.contains("<scan:ColorMode>Grayscale8</scan:ColorMode>"), "{xml}");
        assert!(xml.contains("<scan:MediaSize>Letter</scan:MediaSize>"), "{xml}");
        assert!(xml.contains("<scan:DocumentFormat>application/pdf</scan:DocumentFormat>"), "{xml}");
        assert!(
            !ScanJobRequest::default().scan_settings_xml().contains("Feeder"),
            "the flatbed request must not ask the feeder"
        );
    }

    // ---- parity with the Kotlin tests this port replaces -------------------------------------
    // Each of these mirrors a case the Kotlin suite asserted through ScannerCapabilityProbe.parse.
    // They are named after what they pin, not after the Kotlin method, so the mapping in the header
    // can point at a Rust test for every deleted Kotlin assertion.

    fn range_block(x_min: i32, x_max: i32, x_step: i32, y_min: i32, y_max: i32, y_step: i32) -> String {
        format!(
            "<scan:ResolutionRange>\
<scan:XResolutionRange><scan:Min>{x_min}</scan:Min><scan:Max>{x_max}</scan:Max><scan:Step>{x_step}</scan:Step></scan:XResolutionRange>\
<scan:YResolutionRange><scan:Min>{y_min}</scan:Min><scan:Max>{y_max}</scan:Max><scan:Step>{y_step}</scan:Step></scan:YResolutionRange>\
</scan:ResolutionRange>"
        )
    }

    #[test]
    fn a_platen_and_adf_answer_names_flatbed_adf_duplex_and_the_modes_it_carries() {
        // The shapes are the Kotlin test's: Flatbed inside Platen, AdfDuplex as a flag, an empty
        // <Color/> element, and A4 arriving inside InputSource text rather than a size element.
        let xml = "<ScannerCapabilities><Platen><Flatbed>true</Flatbed></Platen>\
<Adf><AdfSimplex>true</AdfSimplex><AdfDuplex>true</AdfDuplex></Adf>\
<ColorModes><Color/><Grayscale/></ColorModes>\
<SupportedResolutions><DiscreteResolution><XResolution>300</XResolution></DiscreteResolution></SupportedResolutions>\
<InputSource> A4 Letter </InputSource></ScannerCapabilities>";
        let caps = parse_capabilities(xml, "http://192.168.1.10/eSCL/ScannerCapabilities");
        assert!(caps.available);
        assert_eq!(caps.protocol, "eSCL/AirScan");
        assert!(caps.flatbed);
        assert!(caps.adf);
        assert!(caps.duplex);
        assert!(caps.adf_duplexer);
        assert!(caps.resolutions_dpi.contains(&300));
        assert!(caps.color_modes.contains(&"Color".to_string()));
        assert!(caps.page_sizes.contains(&"A4".to_string()));
    }

    #[test]
    fn two_progressions_intersect_on_a_coarser_progression() {
        // X offers 100, 200, 300; Y offers 100 and 300. The shared values are 100 and 300: a step of
        // 200, which is what the rendered range must say.
        let xml = format!(
            "<scan:ScannerCapabilities><scan:PlatenInputCaps>{}</scan:PlatenInputCaps></scan:ScannerCapabilities>",
            range_block(100, 300, 100, 100, 300, 200)
        );
        let caps = parse_capabilities(&xml, "http://10.0.0.9:80/eSCL/ScannerCapabilities");
        assert_eq!(caps.platen_resolutions.range, "100-300-200");
    }

    #[test]
    fn an_absurd_maximum_on_both_axes_still_answers_the_shared_values() {
        // The exact shape the Kotlin test used: 100..2000000000 by 100 against 150..2000000000 by 150.
        // The first shared value is 300 and the walk must stop at the clamp.
        let xml = format!(
            "<scan:ScannerCapabilities><scan:PlatenInputCaps>{}</scan:PlatenInputCaps></scan:ScannerCapabilities>",
            range_block(100, 2_000_000_000, 100, 150, 2_000_000_000, 150)
        );
        let caps = parse_capabilities(&xml, "http://10.0.0.9:80/eSCL/ScannerCapabilities");
        let range = caps.platen_resolutions.range;
        assert!(range.starts_with("300-"), "the first shared value must be 300: {range}");
        let max = range
            .split('-')
            .nth(1)
            .and_then(|value| value.parse::<i32>().ok())
            .expect("a rendered range");
        assert!(max <= MAX_PUBLISHED_DPI, "the walk passed the clamp: {range}");
    }

    #[test]
    fn a_range_published_identically_on_both_axes_renders_min_max_step() {
        let xml = format!(
            "<scan:ScannerCapabilities><scan:SupportedResolutions>{}</scan:SupportedResolutions></scan:ScannerCapabilities>",
            range_block(150, 600, 150, 150, 600, 150)
        );
        let caps = parse_capabilities(&xml, "http://10.0.0.9:80/eSCL/ScannerCapabilities");
        assert_eq!(caps.resolution_range, "150-600-150");
    }

    #[test]
    fn an_x_range_wider_than_y_is_intersected_down_to_y() {
        let xml = format!(
            "<scan:ScannerCapabilities>{}</scan:ScannerCapabilities>",
            range_block(75, 600, 1, 150, 300, 1)
        );
        let caps = parse_capabilities(&xml, "http://10.0.0.9:80/eSCL/ScannerCapabilities");
        assert_eq!(caps.resolution_range, "150-300");
    }

    #[test]
    fn a_list_only_scanner_has_its_list_and_no_range() {
        let xml = "<scan:ScannerCapabilities><scan:SupportedResolutions><scan:DiscreteResolutions>\
<scan:DiscreteResolution><scan:XResolution>300</scan:XResolution><scan:YResolution>300</scan:YResolution></scan:DiscreteResolution>\
</scan:DiscreteResolutions></scan:SupportedResolutions></scan:ScannerCapabilities>";
        let caps = parse_capabilities(xml, "http://10.0.0.9:80/eSCL/ScannerCapabilities");
        assert_eq!(caps.resolution_range, "");
        assert_eq!(caps.resolutions_dpi, vec![300]);
    }

    #[test]
    fn an_x_only_range_is_used_as_published() {
        let xml = "<scan:ScannerCapabilities><scan:PlatenInputCaps>\
<scan:XResolutionRange><scan:Min>75</scan:Min><scan:Max>600</scan:Max><scan:Step>75</scan:Step></scan:XResolutionRange>\
</scan:PlatenInputCaps></scan:ScannerCapabilities>";
        let caps = parse_capabilities(xml, "http://10.0.0.9:80/eSCL/ScannerCapabilities");
        assert_eq!(caps.platen_resolutions.range, "75-600-75");
    }

    #[test]
    fn a_y_only_range_is_used_as_published() {
        let xml = "<scan:ScannerCapabilities><scan:AdfSimplexInputCaps>\
<scan:YResolutionRange><scan:Min>150</scan:Min><scan:Max>300</scan:Max><scan:Step>150</scan:Step></scan:YResolutionRange>\
</scan:AdfSimplexInputCaps></scan:ScannerCapabilities>";
        let caps = parse_capabilities(xml, "http://10.0.0.9:80/eSCL/ScannerCapabilities");
        assert_eq!(caps.adf_resolutions.range, "150-300-150");
    }

    #[test]
    fn the_platen_and_the_feeder_are_read_separately() {
        let xml = format!(
            "<scan:ScannerCapabilities><scan:PlatenInputCaps>{}</scan:PlatenInputCaps>\
<scan:AdfSimplexInputCaps>{}</scan:AdfSimplexInputCaps></scan:ScannerCapabilities>",
            range_block(150, 600, 150, 150, 600, 150),
            range_block(300, 600, 300, 300, 600, 300)
        );
        let caps = parse_capabilities(&xml, "http://10.0.0.9:80/eSCL/ScannerCapabilities");
        assert_eq!(caps.platen_resolutions.range, "150-600-150");
        assert_eq!(caps.adf_resolutions.range, "300-600-300");
    }

    #[test]
    fn a_duplexer_publishes_its_own_block_and_it_is_kept_apart() {
        let xml = format!(
            "<scan:ScannerCapabilities><scan:AdfSimplexInputCaps>{}</scan:AdfSimplexInputCaps>\
<scan:AdfDuplexInputCaps>{}</scan:AdfDuplexInputCaps></scan:ScannerCapabilities>",
            range_block(150, 600, 150, 150, 600, 150),
            range_block(300, 600, 300, 300, 600, 300)
        );
        let caps = parse_capabilities(&xml, "http://10.0.0.9:80/eSCL/ScannerCapabilities");
        assert_eq!(caps.adf_resolutions.range, "150-600-150");
        assert_eq!(caps.adf_duplex_resolutions.range, "300-600-300");
    }

    #[test]
    fn a_scanner_with_no_per_source_block_keeps_the_document_values() {
        let xml = format!(
            "<scan:ScannerCapabilities><scan:SupportedResolutions>{}</scan:SupportedResolutions></scan:ScannerCapabilities>",
            range_block(150, 600, 150, 150, 600, 150)
        );
        let caps = parse_capabilities(&xml, "http://10.0.0.9:80/eSCL/ScannerCapabilities");
        assert!(caps.platen_resolutions.is_empty());
        assert!(caps.adf_resolutions.is_empty());
        assert_eq!(caps.resolution_range, "150-600-150");
    }

    #[test]
    fn a_discrete_list_and_a_range_can_both_be_published() {
        let xml = format!(
            "<scan:ScannerCapabilities><scan:PlatenInputCaps>\
<scan:DiscreteResolutions><scan:DiscreteResolution><scan:XResolution>300</scan:XResolution></scan:DiscreteResolution>\
<scan:DiscreteResolution><scan:XResolution>600</scan:XResolution></scan:DiscreteResolution></scan:DiscreteResolutions>{}\
</scan:PlatenInputCaps></scan:ScannerCapabilities>",
            range_block(150, 600, 150, 150, 600, 150)
        );
        let caps = parse_capabilities(&xml, "http://10.0.0.9:80/eSCL/ScannerCapabilities");
        assert_eq!(caps.platen_resolutions.dpi, vec![300, 600]);
        assert_eq!(caps.platen_resolutions.range, "150-600-150");
    }

    #[test]
    fn a_scanner_that_publishes_no_resolution_at_all_has_no_source_values() {
        let xml = "<scan:ScannerCapabilities><scan:PlatenInputCaps></scan:PlatenInputCaps></scan:ScannerCapabilities>";
        let caps = parse_capabilities(xml, "http://10.0.0.9:80/eSCL/ScannerCapabilities");
        assert!(caps.platen_resolutions.is_empty());
        assert_eq!(caps.platen_resolutions.range, "");
        assert!(caps.resolutions_dpi.is_empty());
    }

    /// Catches: a capability field reaching Kotlin under a different name. The Kotlin side reads
    /// these keys out of this JSON by name, so a rename here delivers an empty capability that reads
    /// exactly like a device that said nothing. This is the seam the port crosses, pinned from the
    /// Rust side; a Kotlin test pins the same JSON from the other side.
    #[test]
    fn the_capability_json_carries_every_key_kotlin_reads() {
        let caps = parse_capabilities(FULL, "http://10.0.0.5:80/eSCL/ScannerCapabilities");
        let json = serde_json::to_string(&caps).expect("the capability serializes");
        for key in [
            "\"available\"", "\"protocol\"", "\"sourceUrl\"", "\"resolutionsDpi\"", "\"colorModes\"",
            "\"pageSizes\"", "\"flatbed\"", "\"adf\"", "\"duplex\"", "\"reason\"",
            "\"colorModeTokens\"", "\"supportedFormats\"", "\"platenMaxWidth\"", "\"platenMaxHeight\"",
            "\"adfMaxWidth\"", "\"adfMaxHeight\"", "\"adfDuplexer\"", "\"feederCapacity\"",
            "\"resolutionRange\"", "\"platenResolutions\"", "\"adfResolutions\"", "\"adfDuplexResolutions\"",
        ] {
            assert!(json.contains(key), "the capability JSON is missing {key}: {json}");
        }
        assert!(json.contains("\"dpi\"") && json.contains("\"range\""), "a source block is missing its fields: {json}");
    }

    #[test]
    fn a_real_capability_answer_fills_the_fields_it_names() {
        let caps = parse_capabilities(FULL, "http://10.0.0.5:80/eSCL/ScannerCapabilities");
        assert!(caps.available);
        assert_eq!(caps.protocol, "eSCL/AirScan");
        assert_eq!(caps.resolutions_dpi, vec![300, 600]);
        // Flatbed is the word "Flatbed", exactly as the Kotlin read it: a Platen block alone is not a
        // flatbed claim, and the port does not upgrade one into the other.
        assert!(!caps.flatbed);
        assert!(caps.adf && caps.adf_duplexer);
        assert_eq!(caps.platen_max_width, 2550);
        assert_eq!(caps.platen_max_height, 3508);
        assert_eq!(caps.adf_max_height, 4200);
        assert_eq!(caps.feeder_capacity, 50);
        assert_eq!(caps.supported_formats, vec!["image/jpeg", "application/pdf"]);
        assert!(caps.color_modes.contains(&"RGB".to_string()));
    }

    #[test]
    fn a_flatbed_is_reported_only_when_the_device_says_flatbed() {
        let xml = "<scan:ScannerCapabilities><scan:Flatbed><scan:PlatenInputCaps></scan:PlatenInputCaps></scan:Flatbed>\
<scan:Adf><scan:AdfSimplexInputCaps></scan:AdfSimplexInputCaps></scan:Adf></scan:ScannerCapabilities>";
        let caps = parse_capabilities(xml, "http://x/");
        assert!(caps.flatbed);
        assert!(caps.adf);
        assert!(!caps.adf_duplexer);
        assert!(!caps.duplex);
    }

    #[test]
    fn an_empty_answer_is_no_capability_and_not_an_available_scanner() {
        let caps = parse_capabilities("   \n ", "http://10.0.0.5/eSCL/ScannerCapabilities");
        assert!(!caps.available);
        assert_eq!(caps.reason, "EMPTY_RESPONSE");
        assert!(caps.resolutions_dpi.is_empty());
        assert!(caps.source_url.is_empty());
    }

    #[test]
    fn a_range_is_built_from_the_values_both_axes_offer() {
        // X 100-600 step 100 and Y 150-600 step 150 share 300 and 600 only. Arithmetic on min, max
        // and step would also claim 150 and 450, which neither axis offers.
        let xml = "<scan:ScannerCapabilities><scan:PlatenInputCaps><scan:SupportedResolutions>\
<scan:XResolutionRange><scan:Min>100</scan:Min><scan:Max>600</scan:Max><scan:Step>100</scan:Step></scan:XResolutionRange>\
<scan:YResolutionRange><scan:Min>150</scan:Min><scan:Max>600</scan:Max><scan:Step>150</scan:Step></scan:YResolutionRange>\
</scan:SupportedResolutions></scan:PlatenInputCaps></scan:ScannerCapabilities>";
        let caps = parse_capabilities(xml, "http://x/");
        assert_eq!(caps.platen_resolutions.range, "300-600-300");
        assert_eq!(caps.resolution_range, "300-600-300");
    }

    #[test]
    fn a_device_publishing_an_absurd_maximum_does_not_get_walked_to_it() {
        // Max 2000000000 with step 1: the walk must stop at MAX_PUBLISHED_DPI instead of counting to
        // two billion. This is the defence the clamp exists for.
        let xml = "<scan:ScannerCapabilities><scan:PlatenInputCaps><scan:XResolutionRange>\
<scan:Min>1</scan:Min><scan:Max>2000000000</scan:Max><scan:Step>1</scan:Step>\
</scan:XResolutionRange></scan:PlatenInputCaps></scan:ScannerCapabilities>";
        let caps = parse_capabilities(xml, "http://x/");
        assert_eq!(caps.platen_resolutions.range, format!("1-{MAX_PUBLISHED_DPI}"));
    }

    #[test]
    fn axes_that_share_no_value_answer_none_rather_than_a_range() {
        let xml = "<scan:ScannerCapabilities><scan:PlatenInputCaps>\
<scan:XResolutionRange><scan:Min>100</scan:Min><scan:Max>200</scan:Max><scan:Step>100</scan:Step></scan:XResolutionRange>\
<scan:YResolutionRange><scan:Min>150</scan:Min><scan:Max>250</scan:Max><scan:Step>100</scan:Step></scan:YResolutionRange>\
</scan:PlatenInputCaps></scan:ScannerCapabilities>";
        let caps = parse_capabilities(xml, "http://x/");
        assert_eq!(caps.platen_resolutions.range, RANGE_NONE);
    }

    #[test]
    fn a_device_that_answers_nothing_yields_no_capability() {
        // Port 1 on loopback: nothing listens. The reason must name the failure and the result must
        // be unavailable - never a capability with empty fields that reads as a scanner.
        let caps = read_capabilities("127.0.0.1", 1, Duration::from_millis(200));
        assert!(!caps.available, "a closed port answered {caps:?}");
        assert!(caps.reason.starts_with("connect failed"), "reason was {}", caps.reason);
    }

    #[test]
    fn a_capability_answer_over_a_real_socket_is_read_and_parsed() {
        let body = FULL.to_string();
        let response = format!(
            "HTTP/1.1 200 OK\r\nContent-Type: application/xml\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
            body.len(),
            body
        );
        let leaked: &'static str = Box::leak(response.into_boxed_str());
        let port = serve_once(leaked);
        let caps = read_capabilities("127.0.0.1", port as i32, Duration::from_secs(2));
        assert!(caps.available, "the answer was not read: {caps:?}");
        assert_eq!(caps.resolutions_dpi, vec![300, 600]);
        assert_eq!(caps.platen_max_width, 2550);
        assert!(caps.source_url.ends_with("/eSCL/ScannerCapabilities"));
    }

    #[test]
    fn a_refused_read_names_the_status_and_claims_no_capability() {
        let response = "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
        let port = serve_once(response);
        let caps = read_capabilities("127.0.0.1", port as i32, Duration::from_secs(2));
        assert!(!caps.available);
        assert_eq!(caps.reason, "HTTP_404");
    }

    #[test]
    fn the_first_port_that_really_answers_wins() {
        let body = FULL.to_string();
        let response = format!(
            "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
            body.len(),
            body
        );
        let leaked: &'static str = Box::leak(response.into_boxed_str());
        let port = serve_once(leaked);
        let caps = probe_first("127.0.0.1", &[1, port as i32], Duration::from_secs(2));
        assert!(caps.available, "the second port was not tried: {caps:?}");
    }
}
