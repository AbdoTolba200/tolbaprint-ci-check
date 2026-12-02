//! # HTTP/HTTPS Web Interface Capability Extractor
//!
//! This module extracts printer capabilities by scraping embedded web interfaces.
//! Many printers provide web-based configuration pages with capability information.

use crate::capabilities::models::*;
use regex::Regex;
use std::collections::HashMap;
use std::io::{Read, Write};
use std::net::{SocketAddr, TcpStream, ToSocketAddrs};
use std::time::Duration;

/// HTTP-specific capability extraction result
#[derive(Debug, Clone)]
pub struct HttpCapabilityResult {
    pub capabilities: PrinterCapabilities,
    pub confidence: f32,
    pub scraped_pages: HashMap<String, String>,
}

/// HTTP capability extractor
pub struct HttpCapabilityExtractor {
    timeout_ms: u64,
    user_agent: String,
}

impl HttpCapabilityExtractor {
    /// Create a new HTTP capability extractor
    pub fn new() -> Self {
        Self {
            timeout_ms: 5000,
            user_agent: "Mozilla/5.0 (compatible; PrinterDiscovery/1.0)".to_string(),
        }
    }

    /// Create with custom settings
    pub fn with_config(timeout_ms: u64, user_agent: String) -> Self {
        Self {
            timeout_ms,
            user_agent,
        }
    }

    /// Extract capabilities from a printer's web interface
    pub fn extract_capabilities(&self, printer: &PrinterDevice) -> Option<HttpCapabilityResult> {
        let mut capabilities = PrinterCapabilities::new();
        let mut scraped_pages = HashMap::new();
        let mut confidence = 0.0;

        // Try known web interface URLs first; endpoint behavior drives trust.
        let base_urls = vec![
            format!("http://{}:80", printer.ip),
            format!("http://{}:631", printer.ip),
            format!("https://{}:443", printer.ip),
            format!("http://{}:8080", printer.ip),
        ];

        for base_url in base_urls {
            if let Some(page_content) = self.fetch_page(&base_url, "/") {
                scraped_pages.insert(format!("{}{}", base_url, "/"), page_content.clone());

                // Analyze main page
                if let Some(page_confidence) =
                    self.analyze_main_page(&page_content, &mut capabilities)
                {
                    confidence += page_confidence;
                }
            }

            // Try status page
            if let Some(status_content) = self.fetch_page(&base_url, "/status") {
                scraped_pages.insert(format!("{}{}", base_url, "/status"), status_content.clone());

                if let Some(status_confidence) =
                    self.analyze_status_page(&status_content, &mut capabilities)
                {
                    confidence += status_confidence;
                }
            }

            // Try config/info page
            for config_path in &["/config", "/info", "/printer", "/hp/device/info"] {
                if let Some(config_content) = self.fetch_page(&base_url, config_path) {
                    scraped_pages.insert(
                        format!("{}{}", base_url, config_path),
                        config_content.clone(),
                    );

                    if let Some(config_confidence) =
                        self.analyze_config_page(&config_content, &mut capabilities)
                    {
                        confidence += config_confidence;
                    }
                }
            }
        }

        if confidence > 0.0 && !scraped_pages.is_empty() {
            // Determine protocol (HTTP or HTTPS)
            let protocol = if scraped_pages.keys().any(|k| k.starts_with("https://")) {
                Protocol::HTTPS
            } else {
                Protocol::HTTP
            };

            capabilities.supported_protocols.push(protocol);
            capabilities.source_protocols.push("HTTP".to_string());

            Some(HttpCapabilityResult {
                capabilities,
                confidence: confidence.min(1.0),
                scraped_pages,
            })
        } else {
            None
        }
    }

    /// Fetch one page over plain HTTP. Shared with the PPD extractor, which retrieves
    /// the queue's PPD from the same web interface.
    pub(crate) fn fetch_page(&self, base_url: &str, path: &str) -> Option<String> {
        let (scheme, host, port) = parse_base_url(base_url)?;
        if !scheme.eq_ignore_ascii_case("http") {
            // HTTPS probing is handled elsewhere in discovery/protocol logic.
            return None;
        }

        let mut addrs = format!("{host}:{port}").to_socket_addrs().ok()?;
        let addr: SocketAddr = addrs.next()?;
        let timeout = Duration::from_millis(self.timeout_ms);
        let mut stream = TcpStream::connect_timeout(&addr, timeout).ok()?;
        let _ = stream.set_read_timeout(Some(timeout));
        let _ = stream.set_write_timeout(Some(timeout));

        let request = format!(
            "GET {path} HTTP/1.1\r\nHost: {host}\r\nUser-Agent: {}\r\nAccept: text/html,*/*;q=0.8\r\nConnection: close\r\n\r\n",
            self.user_agent
        );
        if stream.write_all(request.as_bytes()).is_err() {
            return None;
        }

        let mut response = Vec::with_capacity(8192);
        if stream.read_to_end(&mut response).is_err() || response.is_empty() {
            return None;
        }

        let response_text = String::from_utf8_lossy(&response);
        let mut sections = response_text.splitn(2, "\r\n\r\n");
        let headers = sections.next()?;
        let body = sections.next().unwrap_or_default();

        // Accept only successful/redirect-like responses; ignore auth errors and random banners.
        let status_line = headers.lines().next().unwrap_or_default();
        let status_ok = status_line.contains(" 200 ")
            || status_line.contains(" 201 ")
            || status_line.contains(" 202 ")
            || status_line.contains(" 203 ")
            || status_line.contains(" 204 ")
            || status_line.contains(" 301 ")
            || status_line.contains(" 302 ")
            || status_line.contains(" 303 ")
            || status_line.contains(" 307 ")
            || status_line.contains(" 308 ");
        if !status_ok || body.trim().is_empty() {
            return None;
        }

        Some(body.chars().take(262_144).collect())
    }

    fn analyze_main_page(
        &self,
        content: &str,
        _capabilities: &mut PrinterCapabilities,
    ) -> Option<f32> {
        let mut confidence = 0.0;

        // Look for printer model information
        if content.contains("LaserJet") || content.contains("OfficeJet") {
            confidence += 0.2;
        }

        // Colour and duplex are NOT read from page text: a word on a web page (a menu item, an
        // upsell, a help link) is not a capability report. Only the IPP, PPD and PJL extractors,
        // which read what the device itself reports, set color_modes and duplex_modes.

        if confidence > 0.0 {
            Some(confidence)
        } else {
            None
        }
    }

    fn analyze_status_page(
        &self,
        content: &str,
        capabilities: &mut PrinterCapabilities,
    ) -> Option<f32> {
        let mut confidence = 0.0;

        // Extract toner levels
        let toner_regex = Regex::new(r"Toner\s+(\w+):\s*(\d+)%").unwrap();
        for capture in toner_regex.captures_iter(content) {
            if let (Some(color), Some(level_str)) = (capture.get(1), capture.get(2)) {
                if let Ok(level) = level_str.as_str().parse::<u8>() {
                    capabilities
                        .toner_levels
                        .insert(color.as_str().to_string(), level);
                    confidence += 0.1;
                }
            }
        }

        // Look for status information
        if content.contains("Ready") || content.contains("Idle") {
            confidence += 0.1;
        }

        if confidence > 0.0 {
            Some(confidence)
        } else {
            None
        }
    }

    fn analyze_config_page(
        &self,
        _content: &str,
        _capabilities: &mut PrinterCapabilities,
    ) -> Option<f32> {
        // Nothing is read from page text. Media sizes ("A4", "Letter") and resolutions ("600x600
        // dpi") written anywhere in HTML (a label, a CSS class, help text, one print mode) do not
        // mean the printer reports them as supported. A page that asserts nothing adds no
        // confidence.
        None
    }
}

fn parse_base_url(base_url: &str) -> Option<(String, String, u16)> {
    let scheme_end = base_url.find("://")?;
    let scheme = base_url[..scheme_end].to_string();
    let host_port = &base_url[scheme_end + 3..];
    let mut parts = host_port.splitn(2, ':');
    let host = parts.next()?.trim().to_string();
    let port = parts.next()?.trim().parse::<u16>().ok()?;
    if host.is_empty() {
        return None;
    }
    Some((scheme, host, port))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_http_extractor_creation() {
        let extractor = HttpCapabilityExtractor::new();
        assert_eq!(extractor.timeout_ms, 5000);
        assert!(extractor.user_agent.contains("PrinterDiscovery"));
    }

    #[test]
    fn test_custom_config() {
        let extractor = HttpCapabilityExtractor::with_config(10000, "Custom Agent".to_string());
        assert_eq!(extractor.timeout_ms, 10000);
        assert_eq!(extractor.user_agent, "Custom Agent");
    }

    // A word on a web page is not a capability report. The page text below mentions colour,
    // duplex, A4 and Letter; none of that may become a supported-capability claim.
    // The model name still counts as identity evidence (confidence), nothing else does.

    #[test]
    fn test_analyze_main_page_model_name_is_identity_evidence_only() {
        let extractor = HttpCapabilityExtractor::new();
        let mut capabilities = PrinterCapabilities::new();

        let html = r#"
            <html>
            <body>
                <h1>HP Color LaserJet Pro</h1>
                <p>This printer supports color printing and duplex.</p>
            </body>
            </html>
        "#;

        let confidence = extractor
            .analyze_main_page(html, &mut capabilities)
            .unwrap();
        assert!(confidence > 0.0);
        assert!(capabilities.color_modes.is_empty());
        assert!(capabilities.duplex_modes.is_empty());
    }

    #[test]
    fn test_analyze_main_page_without_a_model_name_asserts_nothing() {
        let extractor = HttpCapabilityExtractor::new();
        let mut capabilities = PrinterCapabilities::new();
        let html = "<p>Upgrade to colour. Duplex unit sold separately. double-sided guide</p>";
        assert!(extractor.analyze_main_page(html, &mut capabilities).is_none());
        assert!(capabilities.color_modes.is_empty());
        assert!(capabilities.duplex_modes.is_empty());
    }

    #[test]
    fn test_analyze_config_page_media_names_on_a_page_are_not_supported_sizes() {
        let extractor = HttpCapabilityExtractor::new();
        let mut capabilities = PrinterCapabilities::new();
        let html = "<html><head><style>.a4{width:210mm}</style></head><body>Letter A4 settings</body></html>";
        let _ = extractor.analyze_config_page(html, &mut capabilities);
        assert!(capabilities.supported_media_sizes.is_empty());
    }

    #[test]
    fn test_analyze_config_page_dpi_text_on_a_page_is_not_a_supported_resolution() {
        let extractor = HttpCapabilityExtractor::new();
        let mut capabilities = PrinterCapabilities::new();
        let html = "<html><body>Print at 600 x 600 dpi or 1200x1200 dpi</body></html>";
        let confidence = extractor.analyze_config_page(html, &mut capabilities);
        assert!(capabilities.resolutions.is_empty());
        assert_eq!(confidence, None, "a page that asserts nothing adds no confidence");
    }

    #[test]
    fn test_parse_base_url() {
        let parsed = parse_base_url("http://192.168.1.20:8080").unwrap();
        assert_eq!(parsed.0, "http");
        assert_eq!(parsed.1, "192.168.1.20");
        assert_eq!(parsed.2, 8080);
    }
}
