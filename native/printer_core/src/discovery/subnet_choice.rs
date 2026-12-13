//! Where the sweep range comes from: the user, the settings, or the network the
//! phone is actually on.
//!
//! The defect this module exists for. The stored subnet shipped as `192.168.1`
//! and nothing derived the subnet from the live network, so on any network that
//! is not 192.168.1/24 the sweep ran over a range with nothing on it. "The LAN is
//! empty" and "we looked somewhere else" were the same answer on screen.
//!
//! The decision is a pure function of data: no sockets, no platform calls, no
//! clock. Android owns the interface list (`NetworkInterface.getNetworkInterfaces`,
//! `isUp`, the addresses and their prefix lengths, and which interface carries the
//! active network) and passes it in; the rule that turns that list into a range
//! lives here, where it can be tested on its own.
//!
//! The rule, in order, and there is nothing after it:
//!   1. an override for this sweep wins over everything;
//!   2. a stored prefix wins over derivation;
//!   3. blank or absent means derive from the interfaces, and derivation only ever
//!      uses the interface the platform named as the active one.
//!
//! There is no fallback to 192.168.1 and no fallback to interface order. When no
//! interface may be swept the answer is "no range", with the reason, which the
//! caller has to show as such.

use serde::Deserialize;

use super::network_scanner::{is_private_subnet_prefix, normalize_subnet_prefix, parse_octet};
use super::scan_policy::{host_out_of_range_refusal, range_inverted_refusal, ScanRefusal};

/// The other half of the engine's code vocabulary: a call the engine could not read at all, as
/// opposed to a sweep it refused. `ScanRefusal` answers "may this network be swept"; this answers
/// "was the request even legible", which is a wiring fault rather than something a person
/// decided. Two tables, pinned together in `scan_policy`'s tests, so no call site can invent a
/// third word.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum CallFault {
    /// The interfaces the platform described arrived as text the engine could not parse.
    UnreadableInterfacesJson,
}

impl CallFault {
    pub fn code(&self) -> &'static str {
        match self {
            CallFault::UnreadableInterfacesJson => "BAD_INTERFACE_JSON",
        }
    }
}

/// One address as the platform reported it, with the prefix length that goes
/// with it. `prefix_len` is the netmask's, so a /24 arrives as 24.
#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct InterfaceAddress {
    pub address: String,
    pub prefix_len: u8,
}

/// One network interface as Android described it.
///
/// `is_up` and `is_default` are the platform's facts (`NetworkInterface.isUp`, and
/// the active network's interface name from `LinkProperties`), not judgements.
/// Whether an address may be swept is decided here from the address itself, so a
/// caller that forgets a flag cannot cause a loopback or link-local sweep.
///
/// `is_default` is required in the wire JSON, not defaulted: an omitted flag would
/// read as "no interface carries the active network", which is a different answer
/// and would turn a caller's mistake into a refusal that looks like a network
/// problem.
#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct NetworkInterface {
    pub name: String,
    pub is_up: bool,
    pub is_default: bool,
    /// The platform's link transport (`wifi`, `cellular`, `vpn`, `ethernet`), or `unknown` when it
    /// did not say. Defaulted on the wire, and deliberately not read here: whether an address may be
    /// swept is decided from the address itself, so a caller that sends no transport parses exactly
    /// as it did before. It is a fact about the link, kept where a log can show it, not a rule.
    ///
    /// Defaulted rather than required because the caller writes it for its own sake; requiring it
    /// would turn a newer caller into a bad request on this engine for no answer's benefit.
    #[serde(default)]
    pub transport: String,
    pub addresses: Vec<InterfaceAddress>,
}

/// Where the range came from. The three are the tri-state the settings have: a
/// per-sweep override, a value the user saved, or nothing saved at all.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SubnetSource {
    /// The user typed a range for this sweep. It wins over everything.
    Override,
    /// The user saved a range in settings. It is used as given, even when the
    /// interface disagrees: a stored value the app silently ignored would be a
    /// setting that does not work.
    Stored,
    /// Nothing was stored (blank or absent), so the range came from the interface
    /// list.
    Derived,
}

impl SubnetSource {
    pub fn label(self) -> &'static str {
        match self {
            SubnetSource::Override => "override",
            SubnetSource::Stored => "stored",
            SubnetSource::Derived => "derived",
        }
    }
}

/// The interface a derived range came from, kept so a wrong choice is visible in
/// the log instead of looking like an empty network.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ChosenInterface {
    pub name: String,
    pub address: String,
    pub prefix_len: u8,
    pub is_default: bool,
    /// The platform's link transport for the interface this range came from. Kotlin reads it off
    /// the range (`parseSubnetRange`) to say which network was swept, so it has to travel with the
    /// chosen interface rather than only with the input facts.
    pub transport: String,
}

/// A range to sweep, with where it came from.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SweepRange {
    /// Three dotted octets, the same shape `authorize_sweep` judges.
    pub prefix: String,
    pub start_host: u8,
    pub end_host: u8,
    pub source: SubnetSource,
    /// `None` for an override or a stored range: the user's range is not tied to
    /// an interface, and claiming it came from one would hide that.
    pub interface: Option<ChosenInterface>,
    /// The network the interface is on, address and mask together: "10.0.0.0/16" for
    /// 10.0.2.15/16. The sweep is one /24 of it, and naming the network is what tells a
    /// person where their printer might be. `None` when the range came from the user.
    pub interface_network: Option<String>,
}

impl SweepRange {
    /// True when part of the interface's own network falls outside the sweep.
    ///
    /// The sweep is the /24 that contains the interface address, so the interface network is
    /// covered whole exactly when it is not wider than a /24: a /16 or a /8 leaves most of itself
    /// unswept and must say so, while a /25 or a /26 sits inside the swept /24 and leaves nothing
    /// out. This is a set comparison - what is outside the swept /24 - and not a size comparison.
    /// Asking "is the prefix 24" called a /25 a partial sweep over a network that was covered
    /// whole, which sends the user looking for a part of the network that was never missed; a
    /// wrong warning is worse than none, because the next thing they do is go and look.
    /// `None` for an override or a stored range: the user's range is not tied to an interface,
    /// and claiming it came from one would hide that.
    pub fn sweep_leaves_part_of_the_network_unswept(&self) -> bool {
        match (&self.interface, self.interface_network.as_deref()) {
            (Some(chosen), Some(network)) => {
                let width = network
                    .rsplit_once('/')
                    .and_then(|(_, mask)| mask.parse::<u32>().ok())
                    .unwrap_or(chosen.prefix_len as u32);
                width < 24
            }
            (Some(chosen), None) => chosen.prefix_len < 24,
            (None, _) => false,
        }
    }
}

/// Why there is no range. Each is a different thing to fix, so they are different
/// answers rather than one "nothing found".
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum NoUsableInterfaceReason {
    /// The platform did not name the interface carrying the active network, so
    /// nothing was chosen. Never resolved by falling back to interface order.
    NoActiveInterfaceNamed,
    /// The active interface was named and is in the list, but none of its
    /// addresses may be swept: down, loopback, link-local, public, or IPv6 only.
    ActiveInterfaceHasNoSweepableAddress { name: String },
    /// The active interface carries a public IPv4 address, and nothing this app may sweep.
    ///
    /// Row 51.89: this case used to be reported as "no interface named", which is a different fact -
    /// the phone is on a network, it is simply one whose addresses may not be swept. The rule does not
    /// change: a public address is still not a range to sweep, and the gate that refuses public
    /// prefixes is untouched. What changes is that the reason and the sentence say so, instead of
    /// sending the person to check a network that is already working.
    ActiveInterfaceHasPublicAddress { name: String },
    /// The phone is on a network that hands out no IPv4 address at all, only IPv6.
    ///
    /// Its own answer rather than "no interface": the person is on a network, and the sentence
    /// built from "no interface" tells them to check something that is already correct. The
    /// sweep still cannot run, and the reason says why.
    ActiveInterfaceIsIpv6Only { name: String },
}

impl NoUsableInterfaceReason {
    pub fn label(&self) -> &'static str {
        match self {
            NoUsableInterfaceReason::NoActiveInterfaceNamed => "noActiveInterfaceNamed",
            NoUsableInterfaceReason::ActiveInterfaceHasNoSweepableAddress { .. } => {
                "activeInterfaceHasNoSweepableAddress"
            }
            NoUsableInterfaceReason::ActiveInterfaceIsIpv6Only { .. } => "activeInterfaceIsIpv6Only",
            NoUsableInterfaceReason::ActiveInterfaceHasPublicAddress { .. } => {
                "activeInterfaceHasPublicAddress"
            }
        }
    }
}

/// The interface to blame when the phone is on a network that gives it no IPv4 address at all.
///
/// Only when *no* up interface carries an IPv4 address. A phone whose Wi-Fi address is public and
/// unsweepable is a different problem, and it keeps the "no sweepable address" answer, because the
/// sentence for that one is not about the address family.
fn ipv6_only_interface(interfaces: &[&NetworkInterface]) -> Option<String> {
    let mut any_ipv4 = false;
    let mut first_ipv6: Option<String> = None;
    for interface in interfaces.iter().filter(|interface| interface.is_up) {
        for address in &interface.addresses {
            match address.address.trim().parse::<std::net::IpAddr>() {
                Ok(std::net::IpAddr::V4(_)) => any_ipv4 = true,
                Ok(std::net::IpAddr::V6(_)) if first_ipv6.is_none() => {
                    first_ipv6 = Some(interface.name.clone());
                }
                _ => {}
            }
        }
    }
    if any_ipv4 {
        None
    } else {
        first_ipv6
    }
}

/// The interface to blame when the phone's only IPv4 addresses are public.
///
/// Only when some up interface carries an IPv4 address that is neither loopback, link-local nor
/// unspecified, and is not private - a real public address this app may not sweep. That is a network
/// that works and a rule that refuses it, which is not the same thing as having no interface at all.
fn public_address_interface(interfaces: &[&NetworkInterface]) -> Option<String> {
    for interface in interfaces.iter().filter(|interface| interface.is_up) {
        for address in &interface.addresses {
            let Some(octets) = parse_ipv4(&address.address) else {
                continue;
            };
            if is_loopback(octets) || is_link_local(octets) || is_unspecified(octets) {
                continue;
            }
            if !is_private_subnet_prefix(&prefix_of(octets)) {
                return Some(interface.name.clone());
            }
        }
    }
    None
}

/// The answer: a range to sweep, or the honest reason there is none.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SubnetChoice {
    Sweep(SweepRange),
    /// 42.4: the requested range is not one this app may sweep, and the reason travels with the
    /// code the run path would give for the same request.
    Refused(ScanRefusal),
    /// No interface the app may sweep. Not a fallback to 192.168.1: a sweep of a
    /// guessed range finds nothing and reads as an empty LAN.
    NoUsableInterface {
        reason: NoUsableInterfaceReason,
        interfaces_seen: usize,
        addresses_seen: usize,
    },
}

/// The decision, as one pure function.
///
/// `override_prefix` is what the user typed for this sweep, `stored_prefix` is
/// what settings hold; either may be absent or blank, and blank counts as absent
/// (that is what "unset" is, once the default is blank instead of 192.168.1).
/// `start_host`/`end_host` are the user's configured host range and are used only
/// for a range the user set: a derived range is the /24's own 1..254.
pub fn choose_sweep_range(
    override_prefix: Option<&str>,
    stored_prefix: Option<&str>,
    start_host: u8,
    end_host: u8,
    interfaces: &[NetworkInterface],
) -> SubnetChoice {
    // 42.4: the range clauses, asked here so a plan refuses what the sweep refuses. Asked once,
    // in the two functions the run path asks, so the two paths cannot word one rule differently.
    if let Some(refusal) = host_out_of_range_refusal(start_host as i32, end_host as i32)
        .or_else(|| range_inverted_refusal(start_host, end_host))
    {
        return SubnetChoice::Refused(refusal);
    }
    if let Some(prefix) = override_prefix.filter(|value| !is_blank(value)) {
        return SubnetChoice::Sweep(user_range(prefix, start_host, end_host, SubnetSource::Override));
    }
    if let Some(prefix) = stored_prefix.filter(|value| !is_blank(value)) {
        return SubnetChoice::Sweep(user_range(prefix, start_host, end_host, SubnetSource::Stored));
    }
    derive(interfaces)
}

fn is_blank(value: &str) -> bool {
    value.trim().is_empty()
}

fn user_range(prefix: &str, start_host: u8, end_host: u8, source: SubnetSource) -> SweepRange {
    SweepRange {
        // The same normalisation the sweep gate uses: "192.168.1." is what the
        // old settings hint told users to type.
        prefix: normalize_subnet_prefix(prefix),
        start_host,
        end_host,
        source,
        interface: None,
        interface_network: None,
    }
}

/// Derive the range from the active interface, or say why there is none.
///
/// Only the interface the platform flagged as the active one is used. There is no
/// name-order fall-through: with no active interface fact, picking `eth0` because
/// it sorts first would sweep an interface the phone is not using (a VPN's tun0
/// sorts before wlan0) and call the result a scan. Among that one interface's
/// addresses, a /24 is preferred because nothing then has to be narrowed, and the
/// address string breaks any remaining tie so the same list always gives the same
/// answer.
fn derive(interfaces: &[NetworkInterface]) -> SubnetChoice {
    let mut addresses_seen = 0usize;
    let active: Vec<&NetworkInterface> = interfaces
        .iter()
        .inspect(|interface| addresses_seen += interface.addresses.len())
        .filter(|interface| interface.is_default)
        .collect();

    if active.is_empty() {
        return SubnetChoice::NoUsableInterface {
            reason: NoUsableInterfaceReason::NoActiveInterfaceNamed,
            interfaces_seen: interfaces.len(),
            addresses_seen,
        };
    }

    let mut candidates: Vec<(ChosenInterface, [u8; 4])> = Vec::new();
    for interface in &active {
        if !interface.is_up {
            continue;
        }
        for address in &interface.addresses {
            let Some(octets) = parse_ipv4(&address.address) else {
                continue;
            };
            if is_loopback(octets) || is_link_local(octets) || is_unspecified(octets) {
                continue;
            }
            // Reuses the sweep gate's own definition of "private", so the derived
            // range can never be one the gate would refuse.
            if !is_private_subnet_prefix(&prefix_of(octets)) {
                continue;
            }
            candidates.push((
                ChosenInterface {
                    name: interface.name.clone(),
                    address: address.address.clone(),
                    prefix_len: address.prefix_len,
                    is_default: interface.is_default,
                    transport: interface.transport.clone(),
                },
                octets,
            ));
        }
    }

    candidates.sort_by(|(a, _), (b, _)| {
        (b.prefix_len == 24)
            .cmp(&(a.prefix_len == 24))
            .then_with(|| a.address.cmp(&b.address))
    });

    match candidates.into_iter().next() {
        Some((chosen, octets)) => {
            let interface_network = network_of(octets, chosen.prefix_len);
            SubnetChoice::Sweep(SweepRange {
                prefix: prefix_of(octets),
                start_host: 1,
                end_host: 254,
                source: SubnetSource::Derived,
                interface: Some(chosen),
                interface_network: Some(interface_network),
            })
        }
        None => SubnetChoice::NoUsableInterface {
            reason: match ipv6_only_interface(&active) {
                Some(name) => NoUsableInterfaceReason::ActiveInterfaceIsIpv6Only { name },
                None => match public_address_interface(&active) {
                    Some(name) => NoUsableInterfaceReason::ActiveInterfaceHasPublicAddress { name },
                    None => NoUsableInterfaceReason::ActiveInterfaceHasNoSweepableAddress {
                        name: active[0].name.clone(),
                    },
                },
            },
            interfaces_seen: interfaces.len(),
            addresses_seen,
        },
    }
}

/// The ranges one sweep covers, and why when it covers none.
///
/// One /24 per interface the phone is on: every interface that is up and carries a private IPv4
/// address, not only the one Android names as the active network. A phone with a VPN up is on two
/// networks at once and the printer may be on either of them; deriving a single range made the
/// answer depend on which network Android happened to call active, so with the VPN up the home
/// Wi-Fi was never swept and with it down the office VPN never was.
///
/// A prefix the user saved is swept as well, never instead of the interfaces. The stored value is a
/// setting, and a setting the app silently stopped using would be one that does not work; but a
/// phone that moved to another network would otherwise keep sweeping the network it used to be on.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SweepPlan {
    pub ranges: Vec<SweepRange>,
    /// True when the stored prefix is one of the ranges, so a caller can say why it was swept
    /// without comparing strings.
    pub stored_included: bool,
    /// Why there is no range at all. Always `Some` when `ranges` is empty.
    pub no_usable: Option<NoUsableInterfaceReason>,
    pub interfaces_seen: usize,
    pub addresses_seen: usize,
    /// The range clauses refused this request, so there is no plan to run. `Some` means `ranges` is
    /// empty and `no_usable` is `None`: a refused range is not a network with nothing on it.
    pub refusal: Option<ScanRefusal>,
}

/// The three things a plan can be, as one answer.
///
/// `ranges` empty means either "refused" or "no network to scan", and a caller that reads
/// `ranges.is_empty()` first reports a refused range as an empty LAN - the wrong family of answer,
/// and the same mistake as a plan and a sweep disagreeing about one range. So the plan says which
/// of the three it is, once, and every caller asks that.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum PlanOutcome<'a> {
    Refused(ScanRefusal),
    NoUsable(NoUsableInterfaceReason),
    Ranges(&'a [SweepRange]),
}

impl SweepPlan {
    pub fn outcome(&self) -> PlanOutcome<'_> {
        if let Some(refusal) = &self.refusal {
            return PlanOutcome::Refused(refusal.clone());
        }
        if let Some(reason) = &self.no_usable {
            return PlanOutcome::NoUsable(reason.clone());
        }
        // `no_usable` is always `Some` when the ranges are empty, so this is a plan with ranges.
        PlanOutcome::Ranges(&self.ranges)
    }
}

/// The plan, as one pure function: the same inputs as [`choose_sweep_range`], one range per network
/// instead of one range in total.
pub fn choose_sweep_ranges(
    override_prefix: Option<&str>,
    stored_prefix: Option<&str>,
    start_host: i32,
    end_host: i32,
    interfaces: &[NetworkInterface],
) -> SweepPlan {
    let interfaces_seen = interfaces.len();
    let addresses_seen = interfaces.iter().map(|i| i.addresses.len()).sum();
    // 42.4: the range clauses, asked before a range is built, from the same two functions the run
    // path asks. The host numbers stay `i32` until they have passed, because a `u8` cannot even see
    // 300 - it would arrive as 44 and the plan would sweep a range nobody asked for, which is the
    // clamp the clause exists to prevent.
    let asked_start = start_host;
    let asked_end = end_host;
    // The order clause needs host numbers, and a value outside `u8` is not one. It is already
    // refused by the clause above, so a `None` here means there is no order to judge yet.
    let as_hosts = u8::try_from(asked_start)
        .ok()
        .zip(u8::try_from(asked_end).ok());
    let refusal = host_out_of_range_refusal(asked_start, asked_end)
        .or_else(|| as_hosts.and_then(|(start, end)| range_inverted_refusal(start, end)));
    if let Some(refusal) = refusal {
        return SweepPlan {
            ranges: Vec::new(),
            stored_included: false,
            no_usable: None,
            interfaces_seen,
            addresses_seen,
            refusal: Some(refusal),
        };
    }
    // Accepted: both numbers are host numbers, and `try_from` says so at this line rather than an
    // `as` cast assuming it.
    let (Ok(start_host), Ok(end_host)) = (u8::try_from(asked_start), u8::try_from(asked_end))
    else {
        // Unreachable: the clause above refuses anything outside 1..=254. If it ever stops, the
        // request is refused rather than narrowed into a different sweep.
        return SweepPlan {
            ranges: Vec::new(),
            stored_included: false,
            no_usable: None,
            interfaces_seen,
            addresses_seen,
            refusal: Some(ScanRefusal::HostOutOfRange {
                start: asked_start,
                end: asked_end,
            }),
        };
    };
    if let Some(prefix) = override_prefix.filter(|value| !is_blank(value)) {
        // A range typed for this sweep is the whole sweep: it is the person saying where to look.
        return SweepPlan {
            ranges: vec![user_range(prefix, start_host, end_host, SubnetSource::Override)],
            stored_included: false,
            no_usable: None,
            refusal: None,
            interfaces_seen,
            addresses_seen,
        };
    }
    let mut ranges = derive_all(interfaces);
    let stored_included = match stored_prefix.filter(|value| !is_blank(value)) {
        Some(prefix) => {
            ranges.insert(0, user_range(prefix, start_host, end_host, SubnetSource::Stored));
            true
        }
        None => false,
    };
    // The name stays `NoActiveInterfaceNamed` even though the rule no longer looks for one active
    // interface: the reason crosses the bridge into a mapper arm, a bridge default and five test
    // files, and renaming it here would reach the screen as an unmapped token. The rename is its own
    // coordinated patch; this one keeps the wire name and says what it means in this comment.
    let no_usable = if ranges.is_empty() {
        // The reason is decided here, so a network that only hands out IPv6 says that rather than
        // reporting no interface at all. The old wire name stays for the other case.
        let all: Vec<&NetworkInterface> = interfaces.iter().collect();
        Some(match ipv6_only_interface(&all) {
            Some(name) => NoUsableInterfaceReason::ActiveInterfaceIsIpv6Only { name },
            // Row 51.89: a public address is its own reason. It used to fall through to "no interface
            // named", so a phone on a public network was told there was no interface when there was.
            None => match public_address_interface(&all) {
                Some(name) => NoUsableInterfaceReason::ActiveInterfaceHasPublicAddress { name },
                None => NoUsableInterfaceReason::NoActiveInterfaceNamed,
            },
        })
    } else {
        None
    };
    SweepPlan {
        ranges,
        stored_included,
        no_usable,
        interfaces_seen,
        addresses_seen,
        refusal: None,
    }
}

/// One /24 per up interface with a private IPv4 address, the active interface's first, and one per
/// network even when an interface carries two addresses on the same one.
fn derive_all(interfaces: &[NetworkInterface]) -> Vec<SweepRange> {
    let mut found: Vec<(bool, SweepRange)> = Vec::new();
    let mut seen: Vec<String> = Vec::new();
    for interface in interfaces {
        if !interface.is_up {
            continue;
        }
        for address in &interface.addresses {
            let Some(octets) = parse_ipv4(&address.address) else {
                continue;
            };
            if is_loopback(octets) || is_link_local(octets) || is_unspecified(octets) {
                continue;
            }
            // The same gate the sweep itself uses: an address this app may not sweep is not a range.
            if !is_private_subnet_prefix(&prefix_of(octets)) {
                continue;
            }
            let prefix = prefix_of(octets);
            if seen.iter().any(|known| known == &prefix) {
                continue;
            }
            seen.push(prefix.clone());
            found.push((
                interface.is_default,
                SweepRange {
                    prefix,
                    start_host: 1,
                    end_host: 254,
                    source: SubnetSource::Derived,
                    interface: Some(ChosenInterface {
                        name: interface.name.clone(),
                        address: address.address.clone(),
                        prefix_len: address.prefix_len,
                        is_default: interface.is_default,
                        transport: interface.transport.clone(),
                    }),
                    interface_network: Some(network_of(octets, address.prefix_len)),
                },
            ));
        }
    }
    // The active interface first, then a stable order, so two runs name the ranges the same way.
    found.sort_by(|(a_default, a), (b_default, b)| {
        b_default.cmp(a_default).then_with(|| a.prefix.cmp(&b.prefix))
    });
    found.into_iter().map(|(_, range)| range).collect()
}

/// Dotted quad, using the same octet rule as the sweep gate: one to three ASCII
/// digits, no signs, no spaces inside. Anything else (an IPv6 address, a
/// hostname) is not an address this sweep model can use.
fn parse_ipv4(text: &str) -> Option<[u8; 4]> {
    let mut octets = [0u8; 4];
    let mut parts = text.trim().split('.');
    for slot in octets.iter_mut() {
        *slot = parse_octet(parts.next()?)?;
    }
    if parts.next().is_some() {
        return None;
    }
    Some(octets)
}

/// The interface's network, address and mask together, so the caller never has to
/// compute one from the other.
fn network_of(octets: [u8; 4], prefix_len: u8) -> String {
    let bits = prefix_len.min(32) as u32;
    let address = u32::from_be_bytes(octets);
    let mask = if bits == 0 { 0 } else { u32::MAX << (32 - bits) };
    let network = address & mask;
    format!(
        "{}.{}.{}.{}/{}",
        network >> 24,
        (network >> 16) & 0xff,
        (network >> 8) & 0xff,
        network & 0xff,
        bits
    )
}

fn prefix_of(octets: [u8; 4]) -> String {
    format!("{}.{}.{}", octets[0], octets[1], octets[2])
}

fn is_loopback(octets: [u8; 4]) -> bool {
    octets[0] == 127
}

fn is_link_local(octets: [u8; 4]) -> bool {
    octets[0] == 169 && octets[1] == 254
}

fn is_unspecified(octets: [u8; 4]) -> bool {
    octets == [0, 0, 0, 0]
}

#[cfg(test)]
mod tests {
    use super::*;

    fn interface(
        name: &str,
        is_up: bool,
        is_default: bool,
        address: &str,
        prefix_len: u8,
    ) -> NetworkInterface {
        NetworkInterface {
            name: name.to_string(),
            is_up,
            is_default,
            transport: String::new(),
            addresses: vec![InterfaceAddress {
                address: address.to_string(),
                prefix_len,
            }],
        }
    }

    fn no_range(choice: SubnetChoice) -> (NoUsableInterfaceReason, usize, usize) {
        match choice {
            SubnetChoice::NoUsableInterface {
                reason,
                interfaces_seen,
                addresses_seen,
            } => (reason, interfaces_seen, addresses_seen),
            other => panic!("expected no range, got {other:?}"),
        }
    }

    /// The emulator the discovery scenarios run on: guest 10.0.2.15/24, host at
    /// 10.0.2.2. This is the test that fails on the old behaviour, where a blank
    /// stored value did not exist and the sweep went to 192.168.1.0/24.
    #[test]
    fn the_plan_says_which_of_its_three_answers_it_is() {
        // 42.4: three answers, one accessor. `ranges` empty means either "refused" or "no network
        // to scan", so a caller that reads `ranges.is_empty()` first reports a refused range as an
        // empty LAN - the wrong family, and the mistake the plan/run disagreement was.
        let refused = choose_sweep_ranges(None, None, 0, 254, &[]);
        assert_eq!(
            refused.outcome(),
            PlanOutcome::Refused(ScanRefusal::HostOutOfRange { start: 0, end: 254 })
        );
        assert!(refused.ranges.is_empty(), "a refusal plans no range");
        assert_eq!(refused.no_usable, None, "a refusal is not an empty network");
        assert!(!refused.stored_included);

        let inverted = choose_sweep_ranges(None, None, 20, 10, &[]);
        assert_eq!(
            inverted.outcome(),
            PlanOutcome::Refused(ScanRefusal::RangeInverted { start: 20, end: 10 })
        );

        // A host number the sweep model cannot hold is refused as the number that was asked for.
        // 300 as a `u8` is 44, and a plan that swept 44 would be the clamp the clause prevents.
        let too_big = choose_sweep_ranges(None, None, 300, 300, &[]);
        assert_eq!(
            too_big.outcome(),
            PlanOutcome::Refused(ScanRefusal::HostOutOfRange { start: 300, end: 300 })
        );
        // The other half of that witness: 44 is a legal host, so a plan that answers 44-44 with a
        // sweep is what makes the refusal above about 300 rather than about 300 having become 44.
        // With both cases the test reds on a `u8` parameter and greens on the `i32` one.
        let forty_four = choose_sweep_ranges(None, Some("10.0.2"), 44, 44, &[]);
        match forty_four.outcome() {
            PlanOutcome::Ranges(ranges) => {
                assert_eq!(ranges.len(), 1);
                assert_eq!(ranges[0].prefix, "10.0.2");
                assert_eq!(ranges[0].start_host, 44);
                assert_eq!(ranges[0].end_host, 44);
            }
            other => panic!("44 is a host number and 44-44 is a range, got {other:?}"),
        }

        let nothing = choose_sweep_ranges(None, None, 1, 254, &[]);
        assert_eq!(
            nothing.outcome(),
            PlanOutcome::NoUsable(NoUsableInterfaceReason::NoActiveInterfaceNamed)
        );

        let interfaces = vec![interface("wlan0", true, true, "10.0.2.15", 24)];
        let sweeping = choose_sweep_ranges(None, None, 1, 254, &interfaces);
        match sweeping.outcome() {
            PlanOutcome::Ranges(ranges) => {
                assert_eq!(ranges.len(), 1);
                assert_eq!(ranges[0].prefix, "10.0.2");
                assert_eq!(ranges[0].start_host, 1);
                assert_eq!(ranges[0].end_host, 254);
            }
            other => panic!("a usable interface must plan a sweep, got {other:?}"),
        }
    }

    #[test]
    fn a_blank_stored_subnet_on_an_emulator_interface_sweeps_10_0_2_not_192_168_1() {
        let interfaces = vec![interface("wlan0", true, true, "10.0.2.15", 24)];
        let choice = choose_sweep_range(None, Some(""), 1, 254, &interfaces);
        let SubnetChoice::Sweep(range) = choice else {
            panic!("a blank stored subnet with a usable interface must derive a range, got {choice:?}");
        };
        assert_eq!(range.prefix, "10.0.2");
        assert_ne!(
            range.prefix, "192.168.1",
            "the old default must not survive as a fallback"
        );
        assert_eq!((range.start_host, range.end_host), (1, 254));
        assert_eq!(range.source, SubnetSource::Derived);
        let chosen = range
            .interface
            .as_ref()
            .expect("a derived range names its interface");
        assert_eq!(chosen.name, "wlan0");
        assert_eq!(chosen.address, "10.0.2.15");
        assert_eq!(range.interface_network.as_deref(), Some("10.0.2.0/24"));
        assert!(!range.sweep_leaves_part_of_the_network_unswept());
    }

    #[test]
    fn an_absent_stored_subnet_derives_the_range_from_the_interface() {
        let interfaces = vec![interface("wlan0", true, true, "192.168.4.31", 24)];
        let SubnetChoice::Sweep(range) = choose_sweep_range(None, None, 1, 254, &interfaces) else {
            panic!("an absent stored subnet must derive");
        };
        assert_eq!(range.prefix, "192.168.4");
        assert_eq!(range.source, SubnetSource::Derived);
    }

    #[test]
    fn a_whitespace_only_stored_subnet_counts_as_unset() {
        let interfaces = vec![interface("wlan0", true, true, "10.0.2.15", 24)];
        let SubnetChoice::Sweep(range) = choose_sweep_range(None, Some("   "), 1, 254, &interfaces)
        else {
            panic!("a whitespace-only stored subnet is unset, not a prefix");
        };
        assert_eq!(range.source, SubnetSource::Derived);
        assert_eq!(range.prefix, "10.0.2");
    }

    #[test]
    fn a_stored_prefix_is_used_even_when_the_interface_disagrees() {
        let interfaces = vec![interface("wlan0", true, true, "10.0.2.15", 24)];
        let SubnetChoice::Sweep(range) =
            choose_sweep_range(None, Some("192.168.1."), 10, 50, &interfaces)
        else {
            panic!("a stored prefix must be used");
        };
        assert_eq!(
            range.prefix, "192.168.1",
            "the stored prefix is swept as stored, trailing dot removed"
        );
        assert_eq!(
            (range.start_host, range.end_host),
            (10, 50),
            "the user's host range is theirs"
        );
        assert_eq!(range.source, SubnetSource::Stored);
        assert_eq!(
            range.interface, None,
            "a stored range is not claimed to come from an interface"
        );
        assert_eq!(range.interface_network, None, "a stored range has no interface network");
    }

    #[test]
    fn a_user_override_wins_over_both_a_stored_prefix_and_the_interface() {
        let interfaces = vec![interface("wlan0", true, true, "10.0.2.15", 24)];
        let SubnetChoice::Sweep(range) =
            choose_sweep_range(Some("10.0.9"), Some("192.168.1"), 2, 100, &interfaces)
        else {
            panic!("an override must produce a range");
        };
        assert_eq!(range.prefix, "10.0.9");
        assert_eq!((range.start_host, range.end_host), (2, 100));
        assert_eq!(range.source, SubnetSource::Override);
    }

    #[test]
    fn a_loopback_interface_is_never_swept() {
        let interfaces = vec![interface("lo", true, true, "127.0.0.1", 8)];
        let (reason, interfaces_seen, addresses_seen) =
            no_range(choose_sweep_range(None, None, 1, 254, &interfaces));
        assert_eq!(
            reason,
            NoUsableInterfaceReason::ActiveInterfaceHasNoSweepableAddress {
                name: "lo".to_string()
            }
        );
        assert_eq!((interfaces_seen, addresses_seen), (1, 1));
    }

    #[test]
    fn a_link_local_interface_is_never_swept() {
        let interfaces = vec![interface("wlan0", true, true, "169.254.10.20", 16)];
        let (reason, _, _) = no_range(choose_sweep_range(None, None, 1, 254, &interfaces));
        assert_eq!(
            reason,
            NoUsableInterfaceReason::ActiveInterfaceHasNoSweepableAddress {
                name: "wlan0".to_string()
            }
        );
    }

    #[test]
    fn an_interface_that_is_not_a_24_sweeps_the_slash_24_that_contains_it() {
        let wider = vec![interface("wlan0", true, true, "10.7.3.9", 16)];
        let SubnetChoice::Sweep(range) = choose_sweep_range(None, None, 1, 254, &wider) else {
            panic!("a /16 with a private address is still sweepable");
        };
        assert_eq!(range.prefix, "10.7.3");
        assert_eq!((range.start_host, range.end_host), (1, 254));
        assert!(
            range.sweep_leaves_part_of_the_network_unswept(),
            "a /16 interface must be reported as not a /24: the sweep is one /24 of it, not the network"
        );
        assert_eq!(
            range.interface_network.as_deref(),
            Some("10.7.0.0/16"),
            "the network must be named, address and mask together, so the caller computes nothing"
        );

        let narrower = vec![interface("wlan0", true, true, "10.0.2.200", 25)];
        let SubnetChoice::Sweep(range) = choose_sweep_range(None, None, 1, 254, &narrower) else {
            panic!("a /25 with a private address is still sweepable");
        };
        assert_eq!(range.prefix, "10.0.2");
        assert!(
            !range.sweep_leaves_part_of_the_network_unswept(),
            "a /25 sits inside the swept /24, so the whole interface network is covered and \
             there is nothing left out to announce"
        );
        assert_eq!(
            range.interface_network.as_deref(),
            Some("10.0.2.128/25"),
            "the network is still named address and mask together, even when it is covered whole"
        );
    }

    #[test]
    fn the_partial_sweep_flag_says_what_was_left_out_and_not_how_long_the_prefix_is() {
        // The flag answers a set question: does any part of the interface's own network fall
        // outside the /24 that is actually swept? The sweep is always the /24 containing the
        // interface address, so the interface network is covered whole exactly when it is not
        // wider than a /24. A /8 and a /16 leave most of the network out and must say so; a /24
        // is the network exactly; a /25 and a /26 sit inside the swept /24, so nothing is left
        // out and there is nothing to announce. All five are named here, in both directions,
        // because a flag that reads "partial" over a complete sweep sends the user looking for a
        // part of the network that was never missed.
        let mut wrong = Vec::new();
        for (address, prefix_len, expected) in [
            ("10.7.3.9", 8u8, true),
            ("10.7.3.9", 16, true),
            ("10.7.3.9", 24, false),
            ("10.0.2.200", 25, false),
            ("10.0.2.200", 26, false),
        ] {
            let interfaces = vec![interface("wlan0", true, true, address, prefix_len)];
            let SubnetChoice::Sweep(range) = choose_sweep_range(None, None, 1, 254, &interfaces) else {
                panic!("a /{prefix_len} with a private address is still sweepable");
            };
            let actual = range.sweep_leaves_part_of_the_network_unswept();
            if actual != expected {
                wrong.push(format!(
                    "/{prefix_len} on {address}: swept {} for an interface network of {:?}, flag said \
                     {actual} and the sweep {} it",
                    range.prefix,
                    range.interface_network,
                    if expected { "leaves part of it out" } else { "covers the whole of" },
                ));
            }
        }
        assert!(
            wrong.is_empty(),
            "the flag must say what the sweep left out, not how long the prefix is:\n{}",
            wrong.join("\n")
        );
    }

    #[test]
    fn no_usable_interface_is_its_own_answer_and_never_falls_back_to_192_168_1() {
        let (reason, interfaces_seen, addresses_seen) =
            no_range(choose_sweep_range(None, None, 1, 254, &[]));
        assert_eq!(reason, NoUsableInterfaceReason::NoActiveInterfaceNamed);
        assert_eq!((interfaces_seen, addresses_seen), (0, 0));

        // A cellular interface with a public address is not a LAN to sweep - and row 51.89 makes it
        // its own reason, because "no interface named" told the person to check a network that works.
        let public = vec![interface("rmnet0", true, true, "203.0.113.5", 24)];
        let (reason, _, _) = no_range(choose_sweep_range(None, None, 1, 254, &public));
        assert_eq!(
            reason,
            NoUsableInterfaceReason::ActiveInterfaceHasPublicAddress {
                name: "rmnet0".to_string()
            }
        );
        // A private address on an interface that is down is still the no-sweepable-address case, so
        // the new reason did not swallow the old one.
        let down = vec![interface("wlan0", false, true, "192.168.1.20", 24)];
        let (reason, _, _) = no_range(choose_sweep_range(None, None, 1, 254, &down));
        assert_eq!(
            reason,
            NoUsableInterfaceReason::ActiveInterfaceHasNoSweepableAddress {
                name: "wlan0".to_string()
            }
        );
    }

    #[test]
    fn a_down_interface_is_not_used() {
        let interfaces = vec![interface("wlan0", false, true, "10.0.2.15", 24)];
        let (reason, _, _) = no_range(choose_sweep_range(None, None, 1, 254, &interfaces));
        assert_eq!(
            reason,
            NoUsableInterfaceReason::ActiveInterfaceHasNoSweepableAddress {
                name: "wlan0".to_string()
            }
        );
    }

    #[test]
    fn the_active_network_interface_wins_over_an_alphabetically_earlier_one() {
        let interfaces = vec![
            interface("tun0", true, false, "10.8.0.6", 24),
            interface("wlan0", true, true, "10.0.2.15", 24),
        ];
        let SubnetChoice::Sweep(range) = choose_sweep_range(None, None, 1, 254, &interfaces) else {
            panic!("the active interface must produce a range");
        };
        assert_eq!(range.prefix, "10.0.2");
        assert_eq!(range.interface.expect("named").name, "wlan0");
    }

    /// The rule that replaced a name-order tie-break: with no active-interface fact
    /// the answer is "no range", not "the interface that sorts first". Two usable
    /// /24s and neither flagged is the VPN case.
    #[test]
    fn without_an_active_interface_fact_the_answer_is_no_range_not_name_order() {
        let interfaces = vec![
            interface("eth0", true, false, "10.4.0.9", 24),
            interface("wlan0", true, false, "10.0.2.15", 24),
        ];
        let (reason, interfaces_seen, addresses_seen) =
            no_range(choose_sweep_range(None, None, 1, 254, &interfaces));
        assert_eq!(
            reason,
            NoUsableInterfaceReason::NoActiveInterfaceNamed,
            "a missing active-interface fact must not be resolved by interface order"
        );
        assert_eq!((interfaces_seen, addresses_seen), (2, 2));
    }

    /// A named active interface that is not in the list reaches here as "no
    /// interface is flagged", which is the same answer: no range.
    #[test]
    fn an_active_interface_that_is_not_in_the_list_is_no_range() {
        let interfaces = vec![interface("eth0", true, false, "10.4.0.9", 24)];
        let (reason, _, _) = no_range(choose_sweep_range(None, None, 1, 254, &interfaces));
        assert_eq!(reason, NoUsableInterfaceReason::NoActiveInterfaceNamed);
    }

    #[test]
    fn an_ipv6_address_is_not_a_range_this_sweep_model_can_use() {
        let interfaces = vec![interface("wlan0", true, true, "fe80::1", 64)];
        let (reason, _, _) = no_range(choose_sweep_range(None, None, 1, 254, &interfaces));
        // The answer used to be "no sweepable address", which is true and which the screen turned
        // into "check that the device is on a network". A network that hands out only IPv6 is a
        // network the person is on, so the reason says that instead.
        assert_eq!(
            reason,
            NoUsableInterfaceReason::ActiveInterfaceIsIpv6Only {
                name: "wlan0".to_string()
            }
        );
    }

    #[test]
    fn an_ipv6_only_network_a_public_network_and_no_interface_each_say_which_they_are() {
        // The plan path the sweep uses, not only the single-range one.
        let v6 = vec![interface("wlan0", true, true, "fe80::1", 64)];
        let plan = choose_sweep_ranges(None, None, 1, 254, &v6);
        assert!(plan.ranges.is_empty());
        assert_eq!(
            plan.no_usable,
            Some(NoUsableInterfaceReason::ActiveInterfaceIsIpv6Only {
                name: "wlan0".to_string()
            })
        );
        // Row 51.89: a public IPv4 address is its own reason. It used to report "no interface named",
        // which sent the person to check a network that is working.
        let public = vec![interface("wlan0", true, true, "8.8.8.8", 24)];
        assert_eq!(
            choose_sweep_ranges(None, None, 1, 254, &public).no_usable,
            Some(NoUsableInterfaceReason::ActiveInterfaceHasPublicAddress {
                name: "wlan0".to_string()
            })
        );
        // Both at once: the IPv4 address decides, so this is not an IPv6-only network - and because
        // that IPv4 address is public, it is the public reason rather than the no-interface one.
        let mixed = vec![interface("wlan0", true, true, "8.8.8.8", 24), interface("wlan1", true, false, "fe80::1", 64)];
        assert_eq!(
            choose_sweep_ranges(None, None, 1, 254, &mixed).no_usable,
            Some(NoUsableInterfaceReason::ActiveInterfaceHasPublicAddress {
                name: "wlan0".to_string()
            })
        );
        // And a phone with nothing up at all is still the no-interface case, so the three stay apart.
        let none = vec![interface("wlan0", false, true, "192.168.1.20", 24)];
        assert_eq!(
            choose_sweep_ranges(None, None, 1, 254, &none).no_usable,
            Some(NoUsableInterfaceReason::NoActiveInterfaceNamed)
        );
    }
}

/// Which local interface a host's address belongs to, and therefore where a connection to it
/// should leave from.
///
/// Three outcomes, and the two unbounds are kept apart on purpose: "the list was read and no
/// interface shares this address's subnet" and "we could not tell, because no list or no address
/// reached us" are different sentences, and neither is the same as a refused connection. A fact
/// that cannot be told from its neighbour is a fact nobody can use.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum InterfaceChoice {
    /// The address is on this interface's subnet; a connection to it should leave from here.
    Bound { name: String, local_address: String },
    /// The list was read and no interface shares the address's subnet. Let the route table decide.
    NoInterfaceOnSubnet,
    /// No usable interface list, or no address to match against it. Let the route table decide.
    NoInterfaces,
}

impl InterfaceChoice {
    /// The wire name of the outcome, the same string in every reply that carries it.
    pub fn outcome(&self) -> &'static str {
        match self {
            InterfaceChoice::Bound { .. } => "bound",
            InterfaceChoice::NoInterfaceOnSubnet => "unboundNoInterfaceOnSubnet",
            InterfaceChoice::NoInterfaces => "unboundNoInterfaces",
        }
    }

    /// The address to bind to, or None when the connection should leave by the route table.
    pub fn local_address(&self) -> Option<std::net::IpAddr> {
        match self {
            InterfaceChoice::Bound { local_address, .. } => local_address.parse().ok(),
            _ => None,
        }
    }

    /// The interface this connection leaves by, when one was chosen.
    pub fn interface_name(&self) -> Option<&str> {
        match self {
            InterfaceChoice::Bound { name, .. } => Some(name.as_str()),
            _ => None,
        }
    }
}

/// Picks the interface to leave by for `host_address`, which must be an address rather than a name:
/// "which interface is on this subnet" is a question about an address, and the caller resolves a
/// name before asking. A name that reaches here is treated as "we could not tell", never as "no
/// interface matches", because those are different answers.
pub fn interface_for_address(interfaces: &[NetworkInterface], host_address: &str) -> InterfaceChoice {
    if interfaces.is_empty() {
        return InterfaceChoice::NoInterfaces;
    }
    let target_bits = match host_address.trim().parse::<std::net::IpAddr>() {
        Ok(std::net::IpAddr::V4(v4)) => u32::from_be_bytes(v4.octets()),
        // The range rule is IPv4-only today; an IPv6 host is not matched to an IPv4 interface.
        Ok(std::net::IpAddr::V6(_)) => return InterfaceChoice::NoInterfaceOnSubnet,
        Err(_) => return InterfaceChoice::NoInterfaces,
    };

    let mut best: Option<(&str, &str, u32, bool)> = None;
    for interface in interfaces {
        if !interface.is_up {
            continue;
        }
        for address in &interface.addresses {
            let local = match address.address.trim().parse::<std::net::IpAddr>() {
                Ok(std::net::IpAddr::V4(v4)) => v4,
                _ => continue,
            };
            let prefix = address.prefix_len.min(32) as u32;
            let mask = if prefix == 0 { 0 } else { u32::MAX << (32 - prefix) };
            if (u32::from_be_bytes(local.octets()) & mask) != (target_bits & mask) {
                continue;
            }
            // The longest prefix wins when two interfaces both claim the address, and the platform's
            // active interface wins a tie: the same ordering the range rule uses.
            let better = match best {
                None => true,
                Some((_, _, best_prefix, _)) => {
                    prefix > best_prefix || (prefix == best_prefix && interface.is_default)
                }
            };
            if better {
                best = Some((
                    interface.name.as_str(),
                    address.address.as_str(),
                    prefix,
                    interface.is_default,
                ));
            }
        }
    }

    match best {
        Some((name, local_address, _, _)) => InterfaceChoice::Bound {
            name: name.to_string(),
            local_address: local_address.to_string(),
        },
        None => InterfaceChoice::NoInterfaceOnSubnet,
    }
}

#[cfg(test)]
mod interface_choice_tests {
    use super::*;

    fn interface(name: &str, up: bool, default: bool, address: &str, prefix: u8) -> NetworkInterface {
        NetworkInterface {
            name: name.to_string(),
            is_up: up,
            is_default: default,
            transport: String::new(),
            addresses: vec![InterfaceAddress {
                address: address.to_string(),
                prefix_len: prefix,
            }],
        }
    }

    #[test]
    fn an_address_on_an_interfaces_subnet_binds_to_that_interface() {
        let interfaces = vec![
            interface("wlan0", true, true, "192.168.21.5", 24),
            interface("tun0", true, false, "10.8.0.6", 24),
        ];
        let choice = interface_for_address(&interfaces, "192.168.21.77");
        assert_eq!(choice.outcome(), "bound");
        assert_eq!(choice.interface_name(), Some("wlan0"));
        assert_eq!(
            choice.local_address().map(|address| address.to_string()),
            Some("192.168.21.5".to_string())
        );
    }

    #[test]
    fn an_address_on_no_interface_subnet_says_so_and_stays_unbound() {
        let interfaces = vec![interface("wlan0", true, true, "192.168.21.5", 24)];
        let choice = interface_for_address(&interfaces, "192.168.99.20");
        assert_eq!(choice.outcome(), "unboundNoInterfaceOnSubnet");
        assert_eq!(choice.local_address(), None);
    }

    #[test]
    fn no_interface_list_is_a_different_answer_from_no_match() {
        let choice = interface_for_address(&[], "192.168.21.77");
        assert_eq!(choice.outcome(), "unboundNoInterfaces");
        assert_eq!(choice.local_address(), None);
        // A hostname is not an address: it is "we could not tell", not "nothing matched".
        let named = interface_for_address(
            &[interface("wlan0", true, true, "192.168.21.5", 24)],
            "printer.local",
        );
        assert_eq!(named.outcome(), "unboundNoInterfaces");
    }

    #[test]
    fn a_down_interface_is_not_a_way_out_and_the_longest_prefix_wins() {
        let interfaces = vec![
            interface("wlan0", false, true, "192.168.21.5", 24),
            interface("eth0", true, false, "192.168.0.9", 16),
            interface("eth1", true, false, "192.168.21.9", 24),
        ];
        let choice = interface_for_address(&interfaces, "192.168.21.77");
        assert_eq!(choice.interface_name(), Some("eth1"));
        assert_eq!(choice.outcome(), "bound");
    }
}
