use serde::{Deserialize, Serialize};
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
const MAX_MODEL_CHARS: usize = 120;

/// §51.40: what an identity read produced. `NotRead` carries the reason, so a caller can tell a
/// printer that said nothing from a reply this reader could not decode. An empty model name means
/// the device answered and named no model; it is never a stand-in for "could not read".
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "state", rename_all = "camelCase")]
pub enum PjlModelRead {
    /// The device answered, and named this model.
    Read { model: String },
    /// The device answered and named no model. The device answering is not a failure, so this sits
    /// beside `Read` and not among the failure kinds.
    NamedNothing,
    /// No model was read. `kind` is the machine-readable answer to "why" and is what a caller
    /// switches on; `reason` is prose for the screen and must never be the thing a caller matches.
    NotRead {
        kind: PjlNotReadKind,
        reason: String,
    },
}

/// Why no model was read. Four kinds because a person acts differently on each: a name that did
/// not resolve is a wrong name or a dead network, a refused connection is a printer that is off or a
/// closed port, silence is a device that heard us and said nothing, and undecodable is a device that
/// answered correctly in a character set we refuse to guess.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum PjlNotReadKind {
    /// The device never answered: the read returned zero bytes.
    NoAnswer,
    /// The device answered, in a character set this reader does not accept. This is our limit, not
    /// the device's failure, and the reason keeps the byte count and offset.
    Undecodable,
    /// The connection was refused, the identity request could not be written, or the read failed.
    Unreachable,
    /// The host name did not resolve to an address, or there was no host to read from.
    NoHost,
}

impl PjlModelRead {
    /// The model, or "" when there is none. Never a replacement-character guess: an undecodable
    /// reply is `NotRead`, and this answers "" for it.
    pub fn model(&self) -> &str {
        match self {
            PjlModelRead::Read { model } => model,
            PjlModelRead::NamedNothing | PjlModelRead::NotRead { .. } => "",
        }
    }

    /// Why no model was read, when the read did not happen.
    pub fn not_read_reason(&self) -> Option<&str> {
        match self {
            PjlModelRead::NotRead { reason, .. } => Some(reason),
            _ => None,
        }
    }

    /// The machine-readable reason, for a caller that must not match on prose.
    pub fn not_read_kind(&self) -> Option<PjlNotReadKind> {
        match self {
            PjlModelRead::NotRead { kind, .. } => Some(*kind),
            _ => None,
        }
    }
}

/// §51.40: the one encoding this reader accepts is UTF-8, stated here once and not as the first rung
/// of a fallback ladder. A ladder (UTF-8, then Latin-1, then a detector) produces the same invented
/// name with more steps. When the bytes do not decode, the answer is "not read" with the reason.
pub fn decode_identity_reply(bytes: &[u8]) -> Result<String, String> {
    match std::str::from_utf8(bytes) {
        Ok(text) => Ok(text.to_string()),
        Err(error) => Err(format!(
            "the reply is not UTF-8 ({} bytes, invalid at offset {}); this reader does not guess an encoding",
            bytes.len(),
            error.valid_up_to()
        )),
    }
}

/// §51.40: the reply as the device sent it, decoded once with the stated encoding, then parsed by
/// `pjl_model_from_reply`. A reply that does not decode is `NotRead`, not a name with holes in it.
pub fn pjl_model_from_reply_bytes(bytes: &[u8]) -> PjlModelRead {
    let text = match decode_identity_reply(bytes) {
        Ok(text) => text,
        Err(reason) => {
            return PjlModelRead::NotRead {
                kind: PjlNotReadKind::Undecodable,
                reason,
            }
        }
    };
    if text.trim().is_empty() {
        return PjlModelRead::NotRead {
            kind: PjlNotReadKind::NoAnswer,
            reason: "the device sent no reply".to_string(),
        };
    }
    let model = pjl_model_from_reply(&text);
    if model.is_empty() {
        PjlModelRead::NamedNothing
    } else {
        PjlModelRead::Read { model }
    }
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
    // §51.40: the cap counts UTF-16 units, not chars, on purpose. It is the cap the Kotlin reader
    // this replaces applied (substring(0, 120) counts UTF-16 code units), so counting chars here
    // would let the two layers disagree about the same reply. Do not "fix" this to chars.
    if text.encode_utf16().count() > MAX_MODEL_CHARS {
        let mut used = 0usize;
        let mut cut = text.len();
        for (index, character) in text.char_indices() {
            let width = character.len_utf16();
            if used + width > MAX_MODEL_CHARS {
                cut = index;
                break;
            }
            used += width;
        }
        text[..cut].trim().to_string()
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

/// §51.40: the identity read, keeping what happened. `Read` names the model the device sent,
/// `NamedNothing` means the device answered and named no model, and `NotRead` carries why no name
/// was read. What a reply means is `pjl_model_from_reply`'s decision, so this adds no second rule.
pub fn read_identity_id(host: &str, port: i32, timeout_ms: i32) -> PjlModelRead {
    let host_clean = host.trim();
    if host_clean.is_empty() {
        return PjlModelRead::NotRead {
            kind: PjlNotReadKind::NoHost,
            reason: "no host to read an identity from".to_string(),
        };
    }
    let timeout = Duration::from_millis(timeout_ms.clamp(200, 10_000) as u64);
    let Ok(mut socket) = TcpStream::connect_timeout(
        &match (host_clean, port as u16).to_socket_addrs() {
            Ok(mut addresses) => match addresses.next() {
                Some(address) => address,
                None => {
                    return PjlModelRead::NotRead {
                        kind: PjlNotReadKind::NoHost,
                        reason: "the host name resolved to no address".to_string(),
                    }
                }
            },
            Err(error) => {
                return PjlModelRead::NotRead {
                    kind: PjlNotReadKind::NoHost,
                    reason: format!("the host name did not resolve: {error}"),
                }
            }
        },
        timeout,
    ) else {
        return PjlModelRead::NotRead {
            kind: PjlNotReadKind::Unreachable,
            reason: "the raw channel refused the connection".to_string(),
        };
    };
    let _ = socket.set_read_timeout(Some(timeout));
    let _ = socket.set_write_timeout(Some(timeout));
    if socket.write_all(identity_id_request()).is_err() {
        return PjlModelRead::NotRead {
            kind: PjlNotReadKind::Unreachable,
            reason: "the identity request could not be written".to_string(),
        };
    }
    let mut buffer = [0u8; 4096];
    let read = match socket.read(&mut buffer) {
        Ok(read) if read > 0 => read,
        Ok(_) => {
            return PjlModelRead::NotRead {
                kind: PjlNotReadKind::NoAnswer,
                reason: "the device sent no reply".to_string(),
            }
        }
        Err(error) => {
            return PjlModelRead::NotRead {
                kind: PjlNotReadKind::Unreachable,
                reason: format!("the read failed: {error}"),
            }
        }
    };
    pjl_model_from_reply_bytes(&buffer[..read])
}

/// The model the device reports, or "" when it says nothing, refuses, or names no model.
///
/// Empty is "no identity", not an identity: a caller that gets "" must not show a model name. This
/// string form is the JNI identity call's contract and cannot carry a reason, so the reason a read
/// failed lives on `read_identity_id`; this returns "" for every not-read state.
pub fn probe_identity_id(host: &str, port: i32, timeout_ms: i32) -> String {
    read_identity_id(host, port, timeout_ms).model().to_string()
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
    // §51.40: the identity is read from the reply bytes with the stated encoding, not from the
    // lossy string above. `raw` is still what the answer lines are cut from, and it can contain
    // replacement characters; a name is never read from those.
    let identity = pjl_model_from_reply_bytes(&buffer[..size]).model().to_string();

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

    /// §51.40 wire contract: the boundary lane parses these literals, so a rename has to fail here
    /// first. Three states, four not-read kinds, camelCase, and the reason is prose that carries no
    /// state of its own.
    #[test]
    fn the_identity_read_states_serialize_to_the_literals_the_app_parses() {
        let read = PjlModelRead::Read {
            model: "HP LaserJet M404dn".to_string(),
        };
        assert_eq!(
            serde_json::to_value(&read).expect("serialize"),
            serde_json::json!({"state": "read", "model": "HP LaserJet M404dn"})
        );
        assert_eq!(
            serde_json::to_value(PjlModelRead::NamedNothing).expect("serialize"),
            serde_json::json!({"state": "namedNothing"})
        );
        for (kind, literal) in [
            (PjlNotReadKind::NoAnswer, "noAnswer"),
            (PjlNotReadKind::Undecodable, "undecodable"),
            (PjlNotReadKind::Unreachable, "unreachable"),
            (PjlNotReadKind::NoHost, "noHost"),
        ] {
            let value = serde_json::to_value(PjlModelRead::NotRead {
                kind,
                reason: "prose".to_string(),
            })
            .expect("serialize");
            assert_eq!(value["state"], serde_json::json!("notRead"));
            assert_eq!(value["kind"], serde_json::json!(literal));
            assert_eq!(value["reason"], serde_json::json!("prose"));
        }
        // A kind the app sends back parses to the same variant, so there is one shape, not two.
        let back: PjlModelRead = serde_json::from_value(serde_json::json!({
            "state": "notRead",
            "kind": "undecodable",
            "reason": "the reply is not UTF-8 (3 bytes, invalid at offset 0); this reader does not guess an encoding"
        }))
        .expect("deserialize");
        assert_eq!(back.not_read_kind(), Some(PjlNotReadKind::Undecodable));
    }

    /// §51.40: a reply in an encoding this reader does not accept is reported not read, with the
    /// reason. Lossy decoding would name a model the printer never sent: a name that looks whole and
    /// is invented, which is the defect this row is about.
    #[test]
    fn a_reply_that_is_not_utf8_is_reported_not_read_rather_than_named() {
        use std::io::Write;
        let listener = TcpListener::bind(("127.0.0.1", 0)).expect("a free port");
        let port = listener.local_addr().expect("a bound address").port();
        let handle = thread::spawn(move || {
            if let Ok((mut stream, _)) = listener.accept() {
                // A model name in Windows-1256 / Latin-1: these four bytes are not valid UTF-8.
                let _ = stream.write_all(
                    b"@PJL INFO ID\r\n\"HP LaserJet \xE3\xCA\xD1\xC8\"\r\n\x1B%-12345X",
                );
            }
        });
        let read = read_identity_id("127.0.0.1", port as i32, 500);
        assert_eq!(
            read.model(),
            "",
            "an unreadable reply must not yield a name"
        );
        assert!(
            !read.model().contains('\u{FFFD}'),
            "a replacement character is not a model name"
        );
        let reason = read
            .not_read_reason()
            .expect("a read that produced no name carries its reason");
        assert!(
            reason.contains("not UTF-8"),
            "the reason names the encoding problem: {reason}"
        );
        drop(handle);
    }

    /// §51.40: the first half of the row's sentence - the name arrives as the printer sent it, in any
    /// encoding. This reply is real UTF-8 Arabic, the one encoding this reader accepts; the test asserts
    /// the name comes through character for character, with no replacement character and no mojibake.
    #[test]
    fn a_model_name_sent_in_arabic_arrives_as_it_was_sent() {
        let reply = "@PJL INFO ID\r\n\"طابعة الاستقبال\"\r\n\u{1B}%-12345X";
        let read = pjl_model_from_reply_bytes(reply.as_bytes());
        assert_eq!(
            read.model(),
            "طابعة الاستقبال",
            "an Arabic model name must arrive as the printer sent it"
        );
        assert!(
            !read.model().contains('\u{FFFD}'),
            "a replacement character is not a model name"
        );
        assert_eq!(
            read.not_read_kind(),
            None,
            "a name was read, so nothing about this reply is not-read"
        );
    }

    /// §51.40: a name longer than the cap is cut between characters, never through one. The cap counts
    /// UTF-16 units on purpose (the cap the Kotlin reader this replaces applied), and a cut placed by
    /// bytes would either panic on a character boundary or return a broken name.
    #[test]
    fn a_long_arabic_name_is_cut_between_characters_not_through_one() {
        let long = "ط".repeat(MAX_MODEL_CHARS + 40);
        let reply = format!("@PJL INFO ID\r\n\"{long}\"\r\n");
        let read = pjl_model_from_reply_bytes(reply.as_bytes());
        let model = read.model();
        assert_eq!(
            model.encode_utf16().count(),
            MAX_MODEL_CHARS,
            "the cap is the one the Kotlin reader applied, counted in UTF-16 units"
        );
        assert!(
            model.chars().all(|character| character == 'ط'),
            "every surviving character is one the device sent: {model:?}"
        );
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
}
