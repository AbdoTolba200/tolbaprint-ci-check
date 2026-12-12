//! Spec 42.3 and 42.4: what must be true before the engine sweeps a subnet.
//!
//! 42.3 (verbatim from the user's document):
//!   منع الاتصال تلقائيًا على شبكة عامة أو غير موثوقة دون تأكيد المستخدم.
//! 42.4 (verbatim):
//!   تنظيم فحص الشبكة الفرعية: تحديد معدل الطلبات، حد أقصى للنطاق، وإشعار واضح بأن التطبيق سيفحص الشبكة.
//!
//! The engine does not classify the network itself. Android owns that fact
//! (NetworkCapabilities) and owns the answer the user gave; this module holds
//! the rule, the limits and the notice text, and returns either an authorised
//! sweep or the reason it was refused. Nothing here opens a socket.

use serde::{Deserialize, Serialize};

use super::network_scanner::{is_private_subnet_prefix, normalize_subnet_prefix, ScanLimits, ScanProfile};

/// How the platform classified the network the phone is on. The Kotlin side
/// decides this from `NetworkCapabilities`; the engine only reads the label.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum NetworkKind {
    /// A LAN the user has used before and kept: home or office.
    Private,
    /// A public network: cafe, hotel, airport.
    Public,
    /// A network the app has no record of, or one whose identity changed.
    Untrusted,
}

impl NetworkKind {
    /// Parses the label the platform sends. An unknown label is `None`; the
    /// caller must then treat the network as `Untrusted`, never as `Private`.
    pub fn from_label(label: &str) -> Option<Self> {
        match label.trim().to_lowercase().as_str() {
            "private" | "known" => Some(NetworkKind::Private),
            "public" | "open" => Some(NetworkKind::Public),
            "untrusted" | "unknown" => Some(NetworkKind::Untrusted),
            _ => None,
        }
    }

    /// 42.3: only a network the app already knows is swept without the user
    /// saying yes. Public and untrusted networks need that confirmation first.
    pub fn needs_confirmation(self) -> bool {
        !matches!(self, NetworkKind::Private)
    }
}

/// The usable address space of one /24: host numbers 1..=254. A fact about IPv4, not a decision -
/// nothing in this crate may change it to make a sweep smaller or larger.
pub const HOSTS_IN_A_SLASH_24: u16 = 254;

/// 42.4 "حد أقصى للنطاق": the most hosts one sweep may cover. The clause puts a ceiling on the
/// range and does not name a number; the number is one /24, the shape the spec measures a sweep on
/// (47.2's performance budget is discovery within five seconds on a /24 network). So the cap reads
/// from the address space instead of repeating the figure, and a cap smaller than one /24 is a
/// different decision that belongs beside this constant, not inside it.
pub const MAX_HOSTS_PER_SWEEP: u16 = HOSTS_IN_A_SLASH_24;

/// 42.4 "إشعار واضح بأن التطبيق سيفحص الشبكة": the notice shown before a sweep.
///
/// 51.57: this is a KEY, not a sentence. The sentence used to live here as an Arabic `&'static str`, and the
/// Flutter bridge put it on screen as-is, so an English screen read Arabic. Text a person reads is resolved in
/// the language the app is speaking, and a Rust constant cannot do that: the app's own tables word this key, in
/// both languages, and substitute the cap ([MAX_HOSTS_PER_SWEEP]) so the number in the sentence cannot drift
/// from the number the sweep is held to.
///
/// The promise the sentence carries ("nothing is sent to the internet") is a privacy promise, and a promise
/// that disappears when the text changes language is not a promise - which is why both tables carry it and a
/// test reads both.
pub const SCAN_NOTICE_KEY: &str = "SCAN_NOTICE";

/// What the UI needs before it asks the user anything.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct SweepNotice {
    /// The key the UI words in the language it is speaking (51.57). Never a sentence.
    pub key: &'static str,
    pub network_kind: NetworkKind,
    /// True when the user must confirm the network itself (42.3), not only the notice.
    pub needs_confirmation: bool,
}

pub fn notice_for(kind: NetworkKind) -> SweepNotice {
    SweepNotice {
        key: SCAN_NOTICE_KEY,
        network_kind: kind,
        needs_confirmation: kind.needs_confirmation(),
    }
}

/// What the user answered for this sweep.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ScanConsent {
    pub network_kind: NetworkKind,
    /// The user confirmed scanning this public or untrusted network, this time.
    pub network_confirmed: bool,
    /// The user saw the notice for this sweep.
    pub notice_acknowledged: bool,
}

/// Why a sweep was refused. Each variant names the clause that refused it.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum ScanRefusal {
    /// 42.3
    NetworkNeedsConfirmation { kind: NetworkKind },
    /// 42.4, the notice clause
    NoticeNotAcknowledged,
    /// 42.4, the range clause: only a private prefix is ever swept.
    PrefixNotPrivate { prefix: String },
    /// 42.4, the consent clause: the app named a network kind the engine has no rule for, so it
    /// cannot say what this network is allowed. A device can produce this (a kind the engine has
    /// not been taught), which is why it is a refusal a person meets and not a wiring fault.
    UnknownNetworkKind { label: String },
    /// 42.4, the range clause: a host number is 1..=254, and a range outside that is
    /// refused rather than clamped into a different sweep.
    HostOutOfRange { start: i32, end: i32 },
    /// 42.4, the range clause
    RangeInverted { start: u8, end: u8 },
    /// 42.4, the range clause
    RangeTooLarge { requested: u16, max: u16 },
}

impl ScanRefusal {
    /// The code every path prints for this refusal. One table, because a refusal worded
    /// twice is how two callers learn two different things about one rule.
    pub fn code(&self) -> &'static str {
        match self {
            ScanRefusal::NetworkNeedsConfirmation { .. } => "NETWORK_NEEDS_CONFIRMATION",
            ScanRefusal::NoticeNotAcknowledged => "NOTICE_NOT_ACKNOWLEDGED",
            ScanRefusal::PrefixNotPrivate { .. } => "PREFIX_NOT_PRIVATE",
            ScanRefusal::UnknownNetworkKind { .. } => "UNKNOWN_NETWORK_KIND",
            ScanRefusal::HostOutOfRange { .. } => "HOST_OUT_OF_RANGE",
            ScanRefusal::RangeInverted { .. } => "RANGE_INVERTED",
            ScanRefusal::RangeTooLarge { .. } => "RANGE_TOO_LARGE",
        }
    }
}

/// 42.4, the range clause, the half about the numbers themselves: both ends are host
/// numbers 1..=254 - the address space of one /24, which is [`HOSTS_IN_A_SLASH_24`] and is not
/// [`MAX_HOSTS_PER_SWEEP`]. The two are the same figure today because the cap is one /24; they are
/// not the same rule, and a host number above a smaller cap would still be a host number.
/// Every path that can carry a range asks this, so a range the sweep will refuse cannot be
/// planned, shown or echoed as one that is fine.
pub fn host_out_of_range_refusal(start_host: i32, end_host: i32) -> Option<ScanRefusal> {
    let last_host = HOSTS_IN_A_SLASH_24 as i32;
    if !(1..=last_host).contains(&start_host) || !(1..=last_host).contains(&end_host) {
        return Some(ScanRefusal::HostOutOfRange {
            start: start_host,
            end: end_host,
        });
    }
    None
}

/// 42.4, the range clause, the half about order: a start after its end is not a range.
pub fn range_inverted_refusal(start_host: u8, end_host: u8) -> Option<ScanRefusal> {
    if start_host > end_host {
        return Some(ScanRefusal::RangeInverted {
            start: start_host,
            end: end_host,
        });
    }
    None
}

/// A sweep that passed every check, carrying the limits it must run under.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AuthorizedSweep {
    pub subnet: String,
    pub start_host: u8,
    pub end_host: u8,
    pub host_count: u16,
    /// 42.4 "تحديد معدل الطلبات": workers, global connection spacing, deadline.
    pub limits: ScanLimits,
    /// 51.57: the notice KEY the UI words in the language it is speaking, not the sentence itself. The field was
    /// called `notice` and held an Arabic sentence, which the Flutter bridge put on screen as-is.
    pub notice_key: &'static str,
    /// The interface address the probes must leave by, when the caller named one. The range was
    /// chosen for a network; without this the route table picks the egress, and a phone with a VPN
    /// up sweeps through the tunnel while the screen says the Wi-Fi network was swept.
    pub local_address: Option<String>,
}

impl AuthorizedSweep {
    /// Name the interface the probes must leave by. Blank and whitespace are treated as unnamed
    /// rather than passed on as an address nothing can bind.
    pub fn leaving_by(mut self, address: Option<&str>) -> Self {
        self.local_address = address
            .map(|value| value.trim().to_string())
            .filter(|value| !value.is_empty());
        self
    }
}

/// The one entry point: decide whether this sweep may run.
///
/// Order matters for the user's experience: the network question (42.3) comes
/// before the notice (42.4), so a public network asks one thing at a time.
pub fn authorize_sweep(
    subnet: &str,
    start_host: u8,
    end_host: u8,
    profile: &ScanProfile,
    consent: &ScanConsent,
) -> Result<AuthorizedSweep, ScanRefusal> {
    if consent.network_kind.needs_confirmation() && !consent.network_confirmed {
        return Err(ScanRefusal::NetworkNeedsConfirmation {
            kind: consent.network_kind,
        });
    }
    if !consent.notice_acknowledged {
        return Err(ScanRefusal::NoticeNotAcknowledged);
    }
    if !is_private_subnet_prefix(subnet) {
        return Err(ScanRefusal::PrefixNotPrivate {
            prefix: normalize_subnet_prefix(subnet),
        });
    }
    // 42.4, the range clause: a host number is 1..=254, and this is the one function that can
    // produce an `AuthorizedSweep` - so the one function that can put a range in front of the
    // scanner. Asked first, in the same order the plan path asks it (`choose_sweep_range`): the two
    // paths judge one rule, and the sentence beside those functions is that they cannot word it
    // differently. Before this, the same request answered HOST_OUT_OF_RANGE from the bridge and
    // from the plan path and RANGE_TOO_LARGE from here.
    //
    // Asked at all because this path did not: a caller handing it `0..=253` passed every check it
    // made - count 254, not inverted, under the cap - and got an authorised sweep covering the
    // network address, a host that does not exist, and stopping one short of .254. The range the
    // person was shown was not the range swept.
    if let Some(refusal) = host_out_of_range_refusal(start_host as i32, end_host as i32) {
        return Err(refusal);
    }
    if let Some(refusal) = range_inverted_refusal(start_host, end_host) {
        return Err(refusal);
    }
    let host_count = (end_host as u16) - (start_host as u16) + 1;
    if host_count > MAX_HOSTS_PER_SWEEP {
        // Unreachable through this function now that the range clause is asked first: a host number
        // is 1..=254 and the cap is exactly that address space, so a range that passes the clause
        // cannot exceed the cap. Kept rather than deleted - RANGE_TOO_LARGE is a code the app words,
        // and taking a code out of the table is a different decision from ordering two checks.
        return Err(ScanRefusal::RangeTooLarge {
            requested: host_count,
            max: MAX_HOSTS_PER_SWEEP,
        });
    }
    Ok(AuthorizedSweep {
        // The scanner sweeps exactly the prefix that was judged, trailing dot removed.
        subnet: normalize_subnet_prefix(subnet),
        start_host,
        end_host,
        host_count,
        limits: ScanLimits::for_profile(profile),
        notice_key: SCAN_NOTICE_KEY,
        // Unnamed here: this function judges whether a sweep may run. The caller that built the
        // range is the one that knows which interface it came from, and `.leaving_by(...)` adds it.
        local_address: None,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn unanswered(kind: NetworkKind) -> ScanConsent {
        ScanConsent {
            network_kind: kind,
            network_confirmed: false,
            notice_acknowledged: false,
        }
    }

    fn ready(kind: NetworkKind) -> ScanConsent {
        ScanConsent {
            network_kind: kind,
            network_confirmed: true,
            notice_acknowledged: true,
        }
    }

    // ---- 42.3: منع الاتصال تلقائيًا على شبكة عامة أو غير موثوقة دون تأكيد المستخدم.

    #[test]
    fn row42_3_public_network_is_refused_without_user_confirmation() {
        let err = authorize_sweep("192.168.1", 1, 254, &ScanProfile::Balanced, &unanswered(NetworkKind::Public))
            .expect_err("a public network must not be swept before the user confirms it");
        assert_eq!(err, ScanRefusal::NetworkNeedsConfirmation { kind: NetworkKind::Public });
    }

    #[test]
    fn row42_3_untrusted_network_is_refused_without_user_confirmation() {
        let err = authorize_sweep("10.0.7", 1, 254, &ScanProfile::Fast, &unanswered(NetworkKind::Untrusted))
            .expect_err("an untrusted network must not be swept before the user confirms it");
        assert_eq!(err, ScanRefusal::NetworkNeedsConfirmation { kind: NetworkKind::Untrusted });
    }

    #[test]
    fn row42_3_private_network_needs_no_confirmation() {
        let sweep = authorize_sweep("192.168.1", 1, 254, &ScanProfile::Balanced, &ready(NetworkKind::Private))
            .expect("a known private network is swept without asking again");
        assert_eq!(sweep.host_count, 254);
    }

    #[test]
    fn row42_3_confirmed_public_network_is_allowed() {
        let sweep = authorize_sweep("192.168.1", 1, 100, &ScanProfile::Fast, &ready(NetworkKind::Public))
            .expect("once the user confirms the public network the sweep may run");
        assert_eq!(sweep.start_host, 1);
    }

    #[test]
    fn row42_3_only_private_networks_skip_the_question() {
        assert!(!NetworkKind::Private.needs_confirmation());
        assert!(NetworkKind::Public.needs_confirmation());
        assert!(NetworkKind::Untrusted.needs_confirmation());
    }

    #[test]
    fn row42_3_an_unrecognised_label_is_never_private() {
        assert_eq!(NetworkKind::from_label("cafe-guest"), None);
        assert_eq!(NetworkKind::from_label("private"), Some(NetworkKind::Private));
        assert_eq!(NetworkKind::from_label("PUBLIC"), Some(NetworkKind::Public));
    }

    // ---- 42.4: تنظيم فحص الشبكة الفرعية: تحديد معدل الطلبات، حد أقصى للنطاق، وإشعار واضح بأن التطبيق سيفحص الشبكة.

    #[test]
    fn row42_4_the_notice_is_required_before_a_sweep() {
        let mut c = unanswered(NetworkKind::Private);
        c.network_confirmed = true;
        let err = authorize_sweep("192.168.1", 1, 254, &ScanProfile::Balanced, &c)
            .expect_err("no sweep without the user seeing the notice");
        assert_eq!(err, ScanRefusal::NoticeNotAcknowledged);
    }

    #[test]
    fn row42_4_the_notice_is_handed_to_the_caller() {
        let notice = notice_for(NetworkKind::Public);
        assert_eq!(notice.key, SCAN_NOTICE_KEY);
        assert!(notice.needs_confirmation);
        assert!(!notice_for(NetworkKind::Private).needs_confirmation);
        let sweep = authorize_sweep("192.168.1", 1, 254, &ScanProfile::Balanced, &ready(NetworkKind::Private))
            .expect("authorised");
        assert_eq!(sweep.notice_key, SCAN_NOTICE_KEY);
    }

    /// A request that reaches past one /24 is refused. This test used to pin WHICH code refused it:
    /// RANGE_TOO_LARGE, which was the gate's own answer and no other path's - the bridge and the plan
    /// path both answer HOST_OUT_OF_RANGE for the same request, because 255 is not a host number. So
    /// the old expectation was pinning the inconsistency rather than the rule. It now pins the answer
    /// all three paths give, and the request is still refused, which is what the name says.
    #[test]
    fn row42_4_a_range_bigger_than_one_slash_24_is_refused() {
        let err = authorize_sweep("192.168.1", 1, 255, &ScanProfile::Balanced, &ready(NetworkKind::Private))
            .expect_err("255 is not a host number, so this range is refused");
        assert_eq!(err, ScanRefusal::HostOutOfRange { start: 1, end: 255 });
        assert_eq!(err.code(), "HOST_OUT_OF_RANGE");
        // The cap still holds the sweep to one /24: the largest range the clause allows is exactly
        // the cap, so a range that passes the clause can never be too large.
        let ok = authorize_sweep("192.168.1", 1, 254, &ScanProfile::Balanced, &ready(NetworkKind::Private))
            .expect("254 hosts is exactly one /24");
        assert_eq!(ok.host_count, MAX_HOSTS_PER_SWEEP);
    }

    #[test]
    fn row42_4_a_prefix_with_a_trailing_dot_is_swept_and_stored_without_it() {
        let sweep = authorize_sweep("192.168.1.", 1, 254, &ScanProfile::Balanced, &ready(NetworkKind::Private))
            .expect("a trailing dot is not a public network");
        assert_eq!(sweep.subnet, "192.168.1");
        assert_eq!(sweep.host_count, 254);
    }

    #[test]
    fn row42_4_a_prefix_with_a_signed_octet_is_refused_as_malformed_not_as_public() {
        let err = authorize_sweep("+192.168.1", 1, 254, &ScanProfile::Balanced, &ready(NetworkKind::Private))
            .expect_err("a signed octet is not a prefix");
        assert_eq!(err, ScanRefusal::PrefixNotPrivate { prefix: "+192.168.1".to_string() });
    }

    /// 51.57: the contract this module owes the UI is a key. It must not carry a sentence in any language,
    /// because whatever language it carried would be shown to a reader of the other one. The sentence and its
    /// privacy promise live in the app's tables now, and their own tests read them in both languages.
    #[test]
    fn row51_57_the_notice_is_a_key_and_carries_no_sentence() {
        assert_eq!(SCAN_NOTICE_KEY, "SCAN_NOTICE");
        assert!(
            SCAN_NOTICE_KEY.is_ascii(),
            "the notice key must not be words in any language: {SCAN_NOTICE_KEY}"
        );
    }

    /// The notice tells the user how much of their network will be touched, so the number in it has to be the
    /// cap the sweep is held to.
    ///
    /// 51.57 moved the sentence to the app's tables, so the pin moves with it and gets stronger: the app
    /// substitutes this constant into both of its sentences at render time, and its own test drives the
    /// substitution with two different caps, so a sentence with a hardcoded number fails there. What is left to
    /// pin here is the cap itself, because that is the value the UI is handed.
    #[test]
    fn row42_4_the_cap_the_notice_states_is_the_cap_the_sweep_is_held_to() {
        assert_eq!(MAX_HOSTS_PER_SWEEP, 254);
        let sweep = authorize_sweep("192.168.1", 1, 254, &ScanProfile::Balanced, &ready(NetworkKind::Private))
            .expect("254 hosts is exactly one /24");
        assert_eq!(sweep.host_count, MAX_HOSTS_PER_SWEEP);
    }

    /// The cap and the host-number range are two rules that share a figure today. The cap is a
    /// decision (one /24, 42.4); the range is the address space of a /24, which is a fact about
    /// IPv4. Pinned separately so a change to either shows up as itself, and so nobody "fixes" a
    /// smaller cap by editing the address space.
    #[test]
    fn row42_4_the_cap_and_the_host_range_are_two_rules_that_share_a_figure() {
        assert_eq!(HOSTS_IN_A_SLASH_24, 254, "one /24 has 254 usable host numbers");
        assert!(host_out_of_range_refusal(1, HOSTS_IN_A_SLASH_24 as i32).is_none());
        assert_eq!(
            host_out_of_range_refusal(1, HOSTS_IN_A_SLASH_24 as i32 + 1),
            Some(ScanRefusal::HostOutOfRange { start: 1, end: 255 })
        );
        assert_eq!(
            host_out_of_range_refusal(0, 254),
            Some(ScanRefusal::HostOutOfRange { start: 0, end: 254 })
        );
    }

    #[test]
    fn row42_4_a_public_prefix_is_refused() {
        let err = authorize_sweep("8.8.8", 1, 254, &ScanProfile::Balanced, &ready(NetworkKind::Private))
            .expect_err("only private prefixes are swept");
        assert_eq!(err, ScanRefusal::PrefixNotPrivate { prefix: "8.8.8".to_string() });
    }

    #[test]
    fn the_range_clauses_are_asked_by_one_function_each() {
        // 42.4: the two halves of the range clause, each stated once and asked by the sweep
        // and by the plan. The codes are the run path's own, so a plan cannot word a refusal
        // the sweep would not use.
        let out = host_out_of_range_refusal(0, 254).expect("0 is not a host");
        assert_eq!(out.code(), "HOST_OUT_OF_RANGE");
        assert_eq!(
            host_out_of_range_refusal(1, 255).map(|refusal| refusal.code()),
            Some("HOST_OUT_OF_RANGE"),
            "255 is out of range before it is too large"
        );
        assert!(host_out_of_range_refusal(1, 254).is_none());
        assert_eq!(
            range_inverted_refusal(20, 10).map(|refusal| refusal.code()),
            Some("RANGE_INVERTED")
        );
        assert!(range_inverted_refusal(10, 10).is_none());
    }

    #[test]
    fn every_refusal_variant_has_its_own_code_and_the_set_is_exactly_this() {
        // 42.4: one table, one code per variant. `ScanRefusal::code` is an exhaustive match, so a
        // new variant cannot compile without an arm; this list is the second lock, because an arm
        // that reuses a neighbour's code compiles fine and leaves two different refusals sharing
        // one word in the app. A code with no surface of its own is a refusal a person
        // experiences as nothing, so adding a variant has to come with somewhere it is shown.
        let every = [
            ScanRefusal::NetworkNeedsConfirmation { kind: NetworkKind::Private },
            ScanRefusal::NoticeNotAcknowledged,
            ScanRefusal::PrefixNotPrivate { prefix: "8.8.8".to_string() },
            ScanRefusal::UnknownNetworkKind { label: "home-ish".to_string() },
            ScanRefusal::HostOutOfRange { start: 0, end: 254 },
            ScanRefusal::RangeInverted { start: 20, end: 10 },
            ScanRefusal::RangeTooLarge { requested: 255, max: MAX_HOSTS_PER_SWEEP },
        ];
        let mut codes: Vec<&str> = every.iter().map(ScanRefusal::code).collect();
        let variants = codes.len();
        codes.sort_unstable();
        codes.dedup();
        assert_eq!(codes.len(), variants, "two variants share a code: {codes:?}");
        assert_eq!(
            codes,
            vec![
                "HOST_OUT_OF_RANGE",
                "NETWORK_NEEDS_CONFIRMATION",
                "NOTICE_NOT_ACKNOWLEDGED",
                "PREFIX_NOT_PRIVATE",
                "RANGE_INVERTED",
                "RANGE_TOO_LARGE",
                "UNKNOWN_NETWORK_KIND",
            ],
            "the table's codes changed; every reader of a code keys on these strings"
        );
        for code in &codes {
            assert!(
                !code.is_empty() && code.chars().all(|c| c.is_ascii_uppercase() || c == '_'),
                "{code} is not a code the app can key its wording on"
            );
        }
    }

    #[test]
    fn the_two_code_tables_do_not_share_a_word() {
        // 42.4: a refusal is about the network the user asked for; a fault is about a call the
        // engine could not read. Different answers to different questions, so different tables -
        // and the tables must not overlap, or one word would mean two things to whoever reads it.
        use crate::discovery::subnet_choice::CallFault;
        let refusals = [
            ScanRefusal::NetworkNeedsConfirmation { kind: NetworkKind::Private }.code(),
            ScanRefusal::NoticeNotAcknowledged.code(),
            ScanRefusal::PrefixNotPrivate { prefix: String::new() }.code(),
            ScanRefusal::UnknownNetworkKind { label: String::new() }.code(),
            ScanRefusal::HostOutOfRange { start: 0, end: 0 }.code(),
            ScanRefusal::RangeInverted { start: 0, end: 0 }.code(),
            ScanRefusal::RangeTooLarge { requested: 0, max: 0 }.code(),
        ];
        let faults = [CallFault::UnreadableInterfacesJson.code()];
        assert_eq!(faults, ["BAD_INTERFACE_JSON"]);
        for fault in faults {
            assert!(!refusals.contains(&fault), "{fault} is in both tables");
        }
    }

    #[test]
    fn no_call_site_writes_a_code_of_its_own() {
        // The tables are the whole vocabulary only if a call site cannot invent a code. A comment
        // may show one in prose; a `"code": "SOMETHING"` in code is the half-a-rule shape that
        // left BAD_INTERFACE_JSON outside the table in the first place.
        for (name, source) in [
            ("lib.rs", include_str!("../lib.rs")),
            ("discovery/boundary.rs", include_str!("boundary.rs")),
            ("discovery/subnet_choice.rs", include_str!("subnet_choice.rs")),
            ("discovery/scan_policy.rs", include_str!("scan_policy.rs")),
        ] {
            for (index, line) in source.lines().enumerate() {
                let code = line.split("//").next().unwrap_or_default();
                assert!(
                    !code.contains("\"code\": \"") && !code.contains("\"code\":\""),
                    "{name}:{} writes a code literal: {line}",
                    index + 1
                );
            }
        }
    }

    #[test]
    fn row42_4_an_inverted_range_is_refused() {
        let err = authorize_sweep("10.0.0", 20, 10, &ScanProfile::Deep, &ready(NetworkKind::Private))
            .expect_err("an inverted range is not a range");
        assert_eq!(err, ScanRefusal::RangeInverted { start: 20, end: 10 });
    }

    #[test]
    fn row42_4_every_profile_carries_a_request_rate_and_a_deadline() {
        for profile in [ScanProfile::Fast, ScanProfile::Balanced, ScanProfile::Deep] {
            let sweep = authorize_sweep("172.16.4", 1, 254, &profile, &ready(NetworkKind::Private))
                .expect("authorised");
            assert!(sweep.limits.max_workers >= 1 && sweep.limits.max_workers <= 32);
            assert!(sweep.limits.min_connect_gap_ms >= 1, "a sweep must be paced");
            assert!(sweep.limits.deadline_ms > 0, "a sweep must end");
        }
        let fast = ScanLimits::for_profile(&ScanProfile::Fast);
        let deep = ScanLimits::for_profile(&ScanProfile::Deep);
        assert!(fast.max_workers >= deep.max_workers);
        assert!(fast.min_connect_gap_ms <= deep.min_connect_gap_ms);
    }

    /// 42.4, the range clause, asked by the gate itself.
    ///
    /// `authorize_sweep` is the only producer of an `AuthorizedSweep`, and the scanner sweeps
    /// exactly the range it carries. Before this, `authorize_sweep("192.168.1", 0, 253, ...)`
    /// returned an authorised sweep: 254 hosts, starting at the network address - which is not a
    /// host - and ending at .253, so .254 was never asked. Both facts the person is shown ("this
    /// network, 254 addresses") would have been false, and neither is visible from the outside.
    #[test]
    fn row42_4_the_gate_refuses_a_range_that_includes_the_network_address() {
        let err = authorize_sweep(
            "192.168.1",
            0,
            253,
            &ScanProfile::Balanced,
            &ready(NetworkKind::Private),
        )
        .expect_err("0 is not a host number");
        assert_eq!(err, ScanRefusal::HostOutOfRange { start: 0, end: 253 });
        assert_eq!(err.code(), "HOST_OUT_OF_RANGE");

        // The range a person is allowed is untouched by this: one /24 is still the whole sweep,
        // and the gate still hands back exactly what was asked for.
        let ok = authorize_sweep(
            "192.168.1",
            1,
            HOSTS_IN_A_SLASH_24 as u8,
            &ScanProfile::Balanced,
            &ready(NetworkKind::Private),
        )
        .expect("1..254 is the address space and the cap");
        assert_eq!(ok.start_host, 1);
        assert_eq!(ok.end_host, 254);
        assert_eq!(ok.host_count, MAX_HOSTS_PER_SWEEP);
    }
}
