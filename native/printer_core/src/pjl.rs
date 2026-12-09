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
    /// Every non-empty line the device answered with, from one write that carries three queries
    /// (`INFO ID`, `INFO STATUS`, `INFO CONFIG`). The three answers arrive as one read and are not
    /// separated here: this field is the answer text, not a status and not a configuration. Nothing
    /// in this file parses it as either, and the name says so rather than claiming the STATUS query
    /// owns lines the CONFIG query also wrote.
    pub answer_lines: Vec<String>,
    pub raw_response: String,
    pub error: String,
}

const UEL: &str = "\u{1b}%-12345X";
const QUERY: &str = "@PJL INFO ID";
/// §51.40: the cap counts UTF-16 code units, not characters. The Kotlin reader this port
/// replaced cut with `substring(0, 120)`, which counts UTF-16 units; while that reader decoded the
/// reply as US-ASCII every character was one unit, so the two counted the same thing. The reply is
/// decoded as UTF-8 now, a character outside the basic plane is two units as it was there, and a cap
/// that counted characters would keep twice as much of the name as the app used to show.
const MAX_MODEL_CHARS: usize = 120;

/// The first [limit] UTF-16 code units of [text], cut on a character boundary.
///
/// Kotlin's `substring(0, 120)` can end on the first half of a surrogate pair; a Rust String cannot
/// hold that half, so a pair that would be split is dropped whole rather than half kept.
fn take_utf16_units(text: &str, limit: usize) -> String {
    let mut out = String::new();
    let mut units = 0usize;
    for character in text.chars() {
        let width = character.len_utf16();
        if units + width > limit {
            break;
        }
        units += width;
        out.push(character);
    }
    out
}

/// 51.6: the model a `@PJL INFO ID` reply carries, or "" when it carries none.
///
/// The reply shapes handled here are the ones real devices send: a quoted model after the echoed
/// query, an unquoted model, a model with no echoed query at all, and the shapes that must not be
/// read as a model - a bare echo, an error line, a bare status number, an empty reply.
pub fn pjl_model_from_reply(response: &str) -> String {
    if response.trim().is_empty() {
        return String::new();
    }
    let normalized = response.replace('\r', "\n");
    let lines: Vec<&str> = normalized.split('\n').collect();
    let query = QUERY.to_lowercase();
    // A model is only a line that follows the query this app asked, or a line that follows an "ID"
    // token. Anything else - a banner, a login prompt, a web page, plain garbage - is not an answer
    // to the question, and reading its first line as a model would put an invented name on the card.
    let query_line = lines.iter().position(|line| {
        let lower = line.trim().to_lowercase();
        lower.starts_with(&query) || lower.contains("info id")
    });
    let Some(index) = query_line else {
        return String::new();
    };
    let candidate = lines[index + 1..]
        .iter()
        .find(|line| !line.trim().is_empty())
        .copied()
        .unwrap_or("");
    clean_pjl_model(candidate)
}

fn clean_pjl_model(raw: &str) -> String {
    let mut text = raw.trim().to_string();
    if let Some(rest) = text.strip_prefix(UEL) {
        text = rest.trim().to_string();
    }
    let lower = text.to_lowercase();
    if lower.starts_with(&QUERY.to_lowercase()) {
        return String::new();
    }
    let chars: Vec<char> = text.chars().collect();
    if chars.len() >= 2 && chars[0] == '"' && chars[chars.len() - 1] == '"' {
        text = chars[1..chars.len() - 1].iter().collect::<String>().trim().to_string();
    }
    if text.to_lowercase().starts_with("@pjl") {
        return String::new();
    }
    // A bare status or page count is not a model name.
    if text.is_empty() || text.chars().all(|c| c.is_ascii_digit() || c.is_whitespace()) {
        return String::new();
    }
    if text.encode_utf16().count() > MAX_MODEL_CHARS {
        take_utf16_units(&text, MAX_MODEL_CHARS).trim().to_string()
    } else {
        text
    }
}


/// §51.6: the exact bytes the identity read writes - one UEL, one `@PJL INFO ID`, one UEL.
///
/// These are the bytes `PjlIdentityReader.requestBytes()` has always written and the bytes the probe
/// guard checks, so the guard is checking what is actually sent. The three-query probe below
/// (`INFO ID`, `INFO STATUS`, `INFO CONFIG`) is a different read with a different cost.
pub fn identity_id_request() -> &'static [u8] {
    b"\x1B%-12345X@PJL INFO ID\r\n\x1B%-12345X"
}

/// The model the device reports, or "" when it says nothing, refuses, or names no model.
///
/// Empty is "no identity", not an identity: a caller that gets "" must not show a model name. What a
/// reply means is `pjl_model_from_reply`'s decision, so this function adds no second rule.
pub fn probe_identity_id(host: &str, port: i32, timeout_ms: i32) -> String {
    let host_clean = host.trim();
    if host_clean.is_empty() {
        return String::new();
    }
    let timeout = Duration::from_millis(timeout_ms.clamp(200, 10_000) as u64);
    let Ok(mut socket) = TcpStream::connect_timeout(
        &match (host_clean, port as u16).to_socket_addrs() {
            Ok(mut addresses) => match addresses.next() {
                Some(address) => address,
                None => return String::new(),
            },
            Err(_) => return String::new(),
        },
        timeout,
    ) else {
        return String::new();
    };
    let _ = socket.set_read_timeout(Some(timeout));
    let _ = socket.set_write_timeout(Some(timeout));
    if socket.write_all(identity_id_request()).is_err() {
        return String::new();
    }
    let mut buffer = [0u8; 4096];
    let read = match socket.read(&mut buffer) {
        Ok(read) if read > 0 => read,
        _ => return String::new(),
    };
    // §51.40: a model line that carried bytes this app cannot decode is not read, rather than shown
    // with replacement characters in place of the name the device sent. The rest of the reply is
    // still decoded lossily, so junk after a clean model line does not cost the model.
    let reply = String::from_utf8_lossy(&buffer[..read]).to_string();
    let model = pjl_model_from_reply(&reply);
    if model.contains('\u{FFFD}') {
        return String::new();
    }
    model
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
            answer_lines: vec![],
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
                answer_lines: vec![],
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
            answer_lines: vec![],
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
                answer_lines: vec![],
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
            answer_lines: vec![],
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
                answer_lines: vec![],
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

    // 51.6: the identity is the device's answer, never the command it echoed back. Every real device
    // echoes the query before answering it, and the old line took the first line containing "ID" -
    // which is the echo "@PJL INFO ID". So the probe reported the question as the model name, and a
    // printer that answered nothing at all looked like it had answered "@PJL INFO ID".
    // pjl_model_from_reply is the parser that already knows the difference (a model only follows the
    // query; a bare echo, a status number and garbage are not models), and it is what
    // probe_identity_id has used all along - one rule for identity, in both reads.
    // §51.40: `raw` stays lossy for the answer lines and the PJL mark, because those are text the
    // caller shows as text; what becomes an identity is refused if it carried undecodable bytes, so
    // a mangled name is "not read" and never a model.
    let identity = {
        let model = pjl_model_from_reply(&raw);
        if model.contains('\u{FFFD}') {
            String::new()
        } else {
            model
        }
    };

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
        answer_lines: lines,
        raw_response: raw,
        error,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::net::TcpListener;
    use std::thread;

    /// Catches: the answer field crossing to Kotlin under a name that says it is a status. The
    /// bridge reads "answerLines" out of this JSON; if the field goes back to a status-only name, or
    /// the key drifts, the Kotlin side silently receives no lines at all - an absent read that would
    /// look like a device that answered nothing.
    #[test]
    fn the_answer_lines_cross_to_kotlin_under_the_name_that_describes_them() {
        let result = PjlProbeResult {
            ok: true,
            classification: "Reachable".to_string(),
            reason: "PJL identity/status query succeeded.".to_string(),
            trace_request_id: "t".to_string(),
            host: "10.0.0.5".to_string(),
            port: 9100,
            identity: "HP LaserJet M404dn".to_string(),
            answer_lines: vec!["@PJL INFO STATUS".to_string(), "CODE=10001".to_string()],
            raw_response: "@PJL INFO STATUS\nCODE=10001\n".to_string(),
            error: String::new(),
        };
        let json = serde_json::to_string(&result).expect("the probe result serializes");
        assert!(json.contains("\"answerLines\""), "the answer field is missing from {json}");
        assert!(
            !json.contains("statusLines"),
            "a status-only name is still on the wire, so the CONFIG answer is being called a status: {json}"
        );
    }

    /// Catches: the identity read writing anything other than one UEL and one read-only INFO ID -
    /// the whole safety claim of the probe, and the bytes the Kotlin probe guard checks.
    #[test]
    fn the_identity_request_is_one_uel_and_one_info_id() {
        let request = String::from_utf8_lossy(identity_id_request()).to_string();
        assert_eq!(request, "\u{1B}%-12345X@PJL INFO ID\r\n\u{1B}%-12345X");
        assert_eq!(request.matches("@PJL").count(), 1, "{request:?}");
        assert!(request.contains("@PJL INFO ID"));
        for forbidden in [
            "SET ", "RESET", "FSAPPEND", "FSDOWNLOAD", "FSQUERY", "USTATUS", "RDYMSG", "OPMSG",
            "DINQUIRE", "EOJ", "JOB ",
        ] {
            assert!(!request.contains(forbidden), "must not write {forbidden}");
        }
        assert!(identity_id_request().len() <= 64, "a probe, not a payload");
    }

    /// Catches: a device that answers nothing reading as a model name. Silence must be "", and "" is
    /// the only thing that means "no identity".
    #[test]
    fn a_silent_device_yields_no_identity() {
        let listener = TcpListener::bind(("127.0.0.1", 0)).expect("a free port");
        let port = listener.local_addr().expect("a bound address").port();
        let handle = thread::spawn(move || {
            if let Ok((_stream, _)) = listener.accept() {
                // accepted and never answered
            }
        });
        let model = probe_identity_id("127.0.0.1", port as i32, 300);
        assert_eq!(model, "", "a silent device must yield no identity");
        drop(handle);
    }

    /// Catches: the probe reporting the command it sent as the device's model. A real device echoes
    /// the query before it answers, so the first line containing "ID" is the echo - the old code made
    /// "@PJL INFO ID" the identity of every printer that answered at all.
    #[test]
    fn pjl_identity_is_the_devices_answer_not_the_echoed_command() {
        use std::io::{Read, Write};
        let listener = TcpListener::bind(("127.0.0.1", 0)).expect("a free port");
        let port = listener.local_addr().expect("a bound address").port();
        let handle = thread::spawn(move || {
            if let Ok((mut stream, _)) = listener.accept() {
                let mut buf = [0u8; 256];
                let _ = stream.read(&mut buf);
                let _ = stream.write_all(
                    b"@PJL INFO ID\r\nHP LaserJet M404dn\r\n@PJL INFO STATUS\r\nCODE=10001\r\n",
                );
                let _ = stream.flush();
            }
        });
        let result = probe("127.0.0.1", port as i32, 500, "t-identity");
        drop(handle);
        assert!(result.ok, "reason={} error={}", result.reason, result.error);
        assert_eq!(
            result.identity, "HP LaserJet M404dn",
            "the identity is the device's answer, not the echoed command; answer_lines={:?}",
            result.answer_lines
        );
        assert!(
            !result.identity.to_ascii_uppercase().contains("@PJL"),
            "a command line came back as the identity: {:?}",
            result.identity
        );
        // The answer lines stay a record of the whole exchange, echo included: the echo is evidence,
        // it is just not an identity.
        assert!(
            result.answer_lines.iter().any(|line| line.contains("@PJL INFO ID")),
            "the echoed query must stay in the answer lines: {:?}",
            result.answer_lines
        );
    }

    /// Catches: silence, an empty reply or a closed port turning into a model name, and a real reply
    /// failing to yield the model it names.
    ///
    /// Not asserted: a reply that is not PJL at all. `pjl_model_from_reply` falls back to the first
    /// non-empty line, so garbage comes back as a "model". That is the landed parser's rule, unchanged
    /// here, and it is named in the patch message rather than tested as if it were intended.
    #[test]
    fn a_reply_without_a_model_and_a_closed_port_both_yield_no_identity() {
        assert_eq!(pjl_model_from_reply(""), "");
        assert_eq!(pjl_model_from_reply("   \r\n  "), "");
        assert_eq!(
            pjl_model_from_reply("@PJL INFO ID\r\nHP LaserJet M404dn\r\n"),
            "HP LaserJet M404dn"
        );
        assert_eq!(probe_identity_id("127.0.0.1", 1, 200), "");
        assert_eq!(probe_identity_id("", 9100, 200), "");
    }

    /// §51.40: the model name reaches the app as the printer sent it. A device that answers in
    /// Arabic over UTF-8 must come back as that text; the US-ASCII decode this read used before
    /// turned every byte above 0x7F into a replacement character, so the card showed a name nobody
    /// had sent.
    ///
    /// Catches: a decode that is not UTF-8, on a reply read off a socket rather than a string handed
    /// straight to the parser.
    #[test]
    fn s51_40_an_arabic_model_name_arrives_as_the_printer_sent_it() {
        use std::io::{Read, Write};
        let arabic = "طابعة المكتب";
        let reply = format!("@PJL INFO ID\r\n{arabic}\r\n");
        let listener = TcpListener::bind(("127.0.0.1", 0)).expect("a free port");
        let port = listener.local_addr().expect("a bound address").port();
        let handle = thread::spawn(move || {
            if let Ok((mut stream, _)) = listener.accept() {
                let mut buf = [0u8; 256];
                let _ = stream.read(&mut buf);
                let _ = stream.write_all(reply.as_bytes());
                let _ = stream.flush();
            }
        });
        let model = probe_identity_id("127.0.0.1", port as i32, 500);
        drop(handle);
        assert_eq!(model, arabic, "the name is the text the device sent, decoded");
    }

    /// §51.40: when the reply cannot be decoded, the answer is "not read", not a name made of
    /// replacement characters. A printer that answers in a legacy single-byte encoding sends bytes
    /// that are not UTF-8, and the card must not present the result as its model.
    ///
    /// Catches: showing the replacement characters as a model. A lossy decode turns these bytes into
    /// a run of U+FFFD, which is a non-empty model name to every caller downstream.
    #[test]
    fn s51_40_a_reply_that_is_not_utf8_is_not_read_rather_than_guessed() {
        use std::io::{Read, Write};
        let listener = TcpListener::bind(("127.0.0.1", 0)).expect("a free port");
        let port = listener.local_addr().expect("a bound address").port();
        let handle = thread::spawn(move || {
            if let Ok((mut stream, _)) = listener.accept() {
                let mut buf = [0u8; 256];
                let _ = stream.read(&mut buf);
                let _ = stream.write_all(b"@PJL INFO ID\r\n");
                // CP1256 bytes for an Arabic model name: 0xD8 opens a two-byte UTF-8 sequence and
                // 0xC7 is not a continuation byte, so the reply is not UTF-8 at all.
                let _ = stream.write_all(&[0xD8, 0xC7, 0xC8, 0xD4, 0xC9, b'\r', b'\n']);
                let _ = stream.flush();
            }
        });
        let model = probe_identity_id("127.0.0.1", port as i32, 500);
        drop(handle);
        assert_eq!(model, "", "a reply this app cannot decode is not read, not guessed");
        assert!(!model.contains('\u{FFFD}'));
    }
}
