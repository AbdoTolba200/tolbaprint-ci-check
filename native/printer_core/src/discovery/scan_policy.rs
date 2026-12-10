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

/// 42.4 "حد أقصى للنطاق": the most hosts one sweep may cover. The spec's own
/// scan target is a /24 (47.2), so the cap is the 254 usable addresses of one /24.
pub const MAX_HOSTS_PER_SWEEP: u16 = 254;

/// 42.4 "إشعار واضح بأن التطبيق سيفحص الشبكة": the notice shown before a sweep.
/// It carries the promise the English Kotlin notice carried ("Nothing is sent to the internet"):
/// a privacy promise that disappears when the text changes language is not a promise, and this
/// is the sentence on screen immediately before the app touches the network.
pub const SCAN_NOTICE_TEXT: &str =
    "سيفحص التطبيق الأجهزة على شبكتك المحلية (حتى 254 عنوانًا) للبحث عن الطابعات. لا يُرسل أي شيء إلى الإنترنت.";

/// What the UI needs before it asks the user anything.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct SweepNotice {
    pub text: &'static str,
    pub network_kind: NetworkKind,
    /// True when the user must confirm the network itself (42.3), not only the notice.
    pub needs_confirmation: bool,
}

pub fn notice_for(kind: NetworkKind) -> SweepNotice {
    SweepNotice {
        text: SCAN_NOTICE_TEXT,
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
    /// 42.4, the range clause
    RangeInverted { start: u8, end: u8 },
    /// 42.4, the range clause
    RangeTooLarge { requested: u16, max: u16 },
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
    pub notice: &'static str,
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
    if start_host > end_host {
        return Err(ScanRefusal::RangeInverted {
            start: start_host,
            end: end_host,
        });
    }
    let host_count = (end_host as u16) - (start_host as u16) + 1;
    if host_count > MAX_HOSTS_PER_SWEEP {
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
        notice: SCAN_NOTICE_TEXT,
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
        assert!(!notice.text.trim().is_empty());
        assert!(notice.needs_confirmation);
        assert!(!notice_for(NetworkKind::Private).needs_confirmation);
        let sweep = authorize_sweep("192.168.1", 1, 254, &ScanProfile::Balanced, &ready(NetworkKind::Private))
            .expect("authorised");
        assert_eq!(sweep.notice, SCAN_NOTICE_TEXT);
    }

    #[test]
    fn row42_4_a_range_bigger_than_one_slash_24_is_refused() {
        let err = authorize_sweep("192.168.1", 1, 255, &ScanProfile::Balanced, &ready(NetworkKind::Private))
            .expect_err("255 hosts is more than one /24");
        assert_eq!(err, ScanRefusal::RangeTooLarge { requested: 255, max: MAX_HOSTS_PER_SWEEP });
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

    #[test]
    fn row42_4_the_notice_keeps_the_privacy_promise_in_the_language_it_is_shown_in() {
        assert!(SCAN_NOTICE_TEXT.contains("لا يُرسل أي شيء إلى الإنترنت"), "{SCAN_NOTICE_TEXT}");
        assert!(SCAN_NOTICE_TEXT.contains("254"), "the notice states the range it covers: {SCAN_NOTICE_TEXT}");
    }

    #[test]
    fn row42_4_a_public_prefix_is_refused() {
        let err = authorize_sweep("8.8.8", 1, 254, &ScanProfile::Balanced, &ready(NetworkKind::Private))
            .expect_err("only private prefixes are swept");
        assert_eq!(err, ScanRefusal::PrefixNotPrivate { prefix: "8.8.8".to_string() });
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
}
