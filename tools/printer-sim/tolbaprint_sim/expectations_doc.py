"""Renders EXPECTATIONS.md from the scenario definitions.

Generated, not hand-written, so the document and the harness cannot drift apart.
"""

from . import scenarios

HEADER = """# What the app must do against each simulated printer

Generated from `tolbaprint_sim/scenarios.py` (`python -m tolbaprint_sim.cli
expectations`). Edit the scenario file, not this document.

Every line here is a behaviour a person can check on the phone. "Must not claim"
is the important half: most of these scenarios exist because a plausible app
would state something it has not established.

Six keys in the workflow matrix are UI flows with no scenario of their own
(file-preview, print-options, queue-duplicate, recovery-after-kill,
settings-export, language-locale). The workflow serves them against `healthy`,
because a step file needs a printer to talk to and none of those six is about a
misbehaving device. A green run of one of them means the UI flow passed against
a healthy simulated printer, and says nothing about what the app does when a
printer misbehaves - that is what the scenarios below are for.
"""


def render():
    out = [HEADER]
    for key in sorted(scenarios.SCENARIOS):
        scenario = scenarios.SCENARIOS[key]
        out.append("\n## `%s` - %s\n" % (key, scenario["title"]))
        out.append("%s\n" % scenario["intent"])
        credentials = scenario["credentials"]
        out.append("**What the device does**\n")
        out.append("- IPP: %s" % _describe_ipp(scenario))
        out.append("- SNMP: %s" % _describe_snmp(scenario))
        out.append("- LPD: %s" % scenario["lpd"].get("mode", "answer"))
        out.append("- raw 9100: %s" % scenario["raw"].get("mode", "answer"))
        if credentials.get("ipp"):
            out.append("- IPP credentials: `%s` / `%s` (%s)"
                       % (credentials["ipp"][0], credentials["ipp"][1],
                          credentials["ipp"][2]))
        if credentials.get("snmp_v3"):
            user, auth, priv = credentials["snmp_v3"]
            out.append("- SNMPv3: user `%s`, auth SHA `%s`, priv AES `%s`"
                       % (user, auth, priv))
        if credentials.get("snmp_community"):
            out.append("- SNMP community: `%s`" % credentials["snmp_community"])
        if scenario.get("expectation_status") == "pending":
            out.append("\n**Status: expectation pending**\n")
            out.append("- The device behaviour below is fixed and covered by the "
                       "self-test. What the app *should* do here is not yet decided, so "
                       "this scenario is neither a pass nor a fail until the required "
                       "behaviour is stated. Do not record a result against it yet.")
        out.append("\n**Expected app behaviour**\n")
        for line in scenario["expected"]:
            out.append("- %s" % line)
        out.append("\n**Must not claim**\n")
        for line in scenario["must_not"]:
            out.append("- %s" % line)
        if scenario.get("known_gaps"):
            out.append("\n**Known gaps against this device**\n")
            for line in scenario["known_gaps"]:
                out.append("- %s" % line)
        out.append("\n**Proves**\n")
        out.append("- %s" % "; ".join(scenario["proves"]))
        out.append("")
    return "\n".join(out) + "\n"


def _describe_ipp(scenario):
    ipp = scenario["ipp"]
    mode = ipp.get("mode", "answer")
    if mode == "closed":
        return "no listener on 631"
    if mode == "silent":
        return "accepts the connection, never answers"
    text = ("answers Get-Printer-Attributes, Get-Jobs, Get-Job-Attributes, "
            "Print-Job and Cancel-Job; media sizes as 1setOf collection")
    if ipp.get("auth"):
        text += "; requires Basic credentials"
    media_types = (scenario.get("device") or {}).get("media_types")
    if media_types:
        text += "; reports media types %s" % ", ".join(media_types)
    text += "; " + _describe_secure_print(scenario)
    hold = (scenario.get("device") or {}).get("job_hold_until_supported")
    if hold:
        text += "; accepts job-hold-until %s" % ", ".join(hold)
    if (scenario.get("device") or {}).get("printer_more_info"):
        text += "; reports printer-more-info"
    icons = (scenario.get("device") or {}).get("printer_icons")
    if icons:
        text += "; reports %d printer icon URI(s)" % len(icons)
    status = ipp.get("unsupported_attributes_status")
    if status:
        text += ("; answers a requested attribute it does not model with status 0x%04X "
                 "and lists the name in the Unsupported Attributes group" % status)
    return text


def _describe_secure_print(scenario):
    """The secure-print state, always stated so absence is never ambiguous.

    PWG 5100.11 6.4.7 gives three states and they must not be collapsed: the
    attribute is absent (no secure print), zero (supported but disabled) or a
    maximum unencrypted password length in octets.
    """
    value = (scenario.get("device") or {}).get("job_password_supported")
    if value is None:
        return "secure print: job-password-supported not reported, so the device has not " \
               "said it can hold a job for release"
    if int(value) == 0:
        return "secure print: job-password-supported = 0 (supported but administratively " \
               "disabled)"
    return "secure print: job-password-supported = %d octets, encryption none, PIN " \
           "length 4 to 8 characters, repertoire iana_us-ascii_digits" % int(value)


def _describe_snmp(scenario):
    snmp = scenario["snmp"]
    mode = snmp.get("mode", "answer")
    if mode == "closed":
        return "no listener on 161"
    if mode == "silent":
        return "port open, every packet dropped"
    versions = []
    if snmp.get("communities"):
        versions.append("v1/v2c community `%s`" % ", ".join(snmp["communities"]))
    else:
        versions.append("v1/v2c refused")
    if snmp.get("users"):
        versions.append("v3 USM user(s) %s"
                        % ", ".join(u["name"] for u in snmp["users"]))
    return "answers " + "; ".join(versions)
