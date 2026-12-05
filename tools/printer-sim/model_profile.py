"""Model profiles: what a simulated printer is, as data.

The harness already has ONE identity source. `PrinterModel` holds the make and model,
and every surface is built from it: the IPP printer attributes, the Printer MIB tables
and the mDNS TXT records all read the same fields (`harness.py`: `ty`, `product`,
`usb_MDL` come from `model.make_model`, the instance name from `model.name`). So naming
a model does not need a new code path on any protocol - it needs a profile that fills
`PrinterModel`, and IPP, SNMP and mDNS follow.

This module is that fill. A profile is a JSON document:

    {
      "id": "vendor-model-slug",
      "manufacturer": "Vendor",
      "modelName": "Model Name",
      "modelCode": "M404dn",
      "device": { ...PrinterModel keyword arguments... }
    }

`device` keys are validated against `PrinterModel.__init__` itself, by signature, not by a
list copied here. A misspelled key is an error at load time, never a value that silently
does nothing - which is the failure mode that would make a simulated printer quietly
wrong while a run still passed.

What a profile must NOT contain: supply levels, current state, or anything else that is a
live reading. Those come from the device's own behaviour and from the scenario's policy.
A profile says what the model IS, never what it is doing.
"""

import inspect
import json
import os
import sys


class ProfileError(Exception):
    """A profile that cannot be used. Raised, never downgraded to a warning."""


def _device_parameters():
    """The keyword arguments PrinterModel accepts, read from its signature."""
    from .printer_model import PrinterModel

    params = inspect.signature(PrinterModel.__init__).parameters
    return {name for name in params if name != "self"}


def load(path):
    """Load and validate one profile file. Returns the profile as a dict."""
    with open(path, "r", encoding="utf-8") as handle:
        try:
            profile = json.load(handle)
        except ValueError as error:
            raise ProfileError("%s is not valid JSON: %s" % (path, error))
    return validate(profile, path)


def validate(profile, origin="<profile>"):
    for key in ("id", "manufacturer", "modelName"):
        if not isinstance(profile.get(key), str) or not profile[key].strip():
            raise ProfileError("%s: %r is required and must be a non-empty string" % (origin, key))
    device = profile.get("device")
    if not isinstance(device, dict):
        raise ProfileError("%s: 'device' is required and must be an object" % origin)
    known = _device_parameters()
    unknown = sorted(set(device) - known)
    if unknown:
        raise ProfileError(
            "%s: 'device' has keys PrinterModel does not accept: %s (accepted: %s)"
            % (origin, ", ".join(unknown), ", ".join(sorted(known))))
    return profile


def _coerce(device):
    """Turn the JSON shapes for supplies and trays into the model's own objects.

    A profile is data, so it cannot hold Python objects. `supplies` and `trays` are lists
    of objects in PrinterModel, so they are built here from dicts - and an unknown key is
    an error, for the same reason a misspelled device key is.
    """
    from .printer_model import Supply, Tray

    device = dict(device)
    if isinstance(device.get("supplies"), list):
        built = []
        for entry in device["supplies"]:
            if not isinstance(entry, dict):
                raise ProfileError("supplies entries must be objects")
            unknown = sorted(set(entry) - {"description", "type_name", "level", "max_capacity", "unit"})
            if unknown:
                raise ProfileError("supply has keys Supply does not accept: %s" % ", ".join(unknown))
            built.append(Supply(**entry))
        device["supplies"] = built
    if isinstance(device.get("trays"), list):
        built = []
        for entry in device["trays"]:
            if not isinstance(entry, dict):
                raise ProfileError("trays entries must be objects")
            unknown = sorted(set(entry) - {"index", "name", "media_name", "level", "max_capacity",
                                           "subunit_status", "type_name", "media_type"})
            if unknown:
                raise ProfileError("tray has keys Tray does not accept: %s" % ", ".join(unknown))
            built.append(Tray(**entry))
        device["trays"] = built
    return device


def device_kwargs(profile, overrides=None):
    """PrinterModel keyword arguments for a profile.

    `name` and `make_model` are filled from the identity when the profile leaves them
    out, so the model name a user sees, the IPP make-and-model, the SNMP sysDescr and the
    mDNS TXT record cannot disagree. `overrides` (a scenario's own `device` block) win
    over the profile: a scenario may break a specific model on purpose, and that is the
    one place it is allowed to.
    """
    kwargs = _coerce(profile.get("device") or {})
    name = profile.get("modelName", "").strip()
    manufacturer = profile.get("manufacturer", "").strip()
    code = (profile.get("modelCode") or "").strip()
    kwargs.setdefault("name", name)
    make_model = "%s %s" % (manufacturer, name) if manufacturer else name
    if code and code.lower() not in make_model.lower():
        make_model = "%s %s" % (make_model, code)
    kwargs.setdefault("make_model", make_model)
    kwargs.setdefault("info", make_model)
    if overrides:
        kwargs.update(_coerce(overrides))
    return kwargs


def list_profiles(directory):
    """Every valid profile in a directory, by id. Invalid files are reported, not skipped."""
    found, broken = {}, []
    if not os.path.isdir(directory):
        return found, broken
    for entry in sorted(os.listdir(directory)):
        if not entry.endswith(".json"):
            continue
        path = os.path.join(directory, entry)
        try:
            profile = load(path)
        except ProfileError as error:
            broken.append(str(error))
            continue
        if profile["id"] in found:
            broken.append("%s: duplicate id %r (also in %s)"
                          % (path, profile["id"], found[profile["id"]]["_path"]))
            continue
        profile["_path"] = path
        found[profile["id"]] = profile
    return found, broken


def find(directory, profile_id):
    """One profile by id, or ProfileError listing what is available."""
    found, broken = list_profiles(directory)
    if profile_id in found:
        return found[profile_id]
    raise ProfileError("no profile %r in %s; available: %s%s"
                       % (profile_id, directory, ", ".join(sorted(found)) or "none",
                          ("; broken: " + "; ".join(broken)) if broken else ""))


def _selftest():
    import tempfile
    from .printer_model import PrinterModel

    ok = 0

    def check(label, condition):
        nonlocal ok
        if not condition:
            raise SystemExit("FAIL " + label)
        ok += 1

    good = {"id": "lab-lp-100", "manufacturer": "TolbaPrint Lab",
            "modelName": "LP-100", "modelCode": "LP100",
            "device": {"media_supported": ["iso_a4_210x297mm"], "sides_supported": ["one-sided"]}}
    validate(good)
    kwargs = device_kwargs(good)
    model = PrinterModel(**kwargs)
    check("make_model carries manufacturer and model", model.make_model == "TolbaPrint Lab LP-100 LP100")
    check("name is the model name", model.name == "LP-100")
    check("profile device keys reach the model", model.sides_supported == ["one-sided"])

    # identity defaults cannot disagree across surfaces: both read make_model / name
    check("info follows identity", model.info == model.make_model)

    # a typo is an error, not a silent no-op
    bad = dict(good, device={"media_suported": ["iso_a4_210x297mm"]})
    try:
        validate(bad)
        raise SystemExit("FAIL a misspelled device key was accepted")
    except ProfileError as error:
        check("misspelled key names the culprit", "media_suported" in str(error))

    # required fields
    for missing in ("id", "manufacturer", "modelName"):
        broken = dict(good)
        broken.pop(missing)
        try:
            validate(broken)
            raise SystemExit("FAIL missing %s was accepted" % missing)
        except ProfileError:
            ok += 1

    # overrides win, and only over the keys given
    over = device_kwargs(good, {"sides_supported": ["two-sided-long-edge"]})
    check("scenario override wins", over["sides_supported"] == ["two-sided-long-edge"])
    check("other keys survive the override", over["media_supported"] == ["iso_a4_210x297mm"])

    # a directory with one good and one broken file reports both
    with tempfile.TemporaryDirectory() as tmp:
        with open(os.path.join(tmp, "a.json"), "w", encoding="utf-8") as handle:
            json.dump(good, handle)
        with open(os.path.join(tmp, "b.json"), "w", encoding="utf-8") as handle:
            json.dump({"id": "x"}, handle)
        found, broken = list_profiles(tmp)
        check("good profile found", "lab-lp-100" in found)
        check("broken profile reported", len(broken) == 1)

    print("model_profile selftest: %d checks pass" % ok)


if __name__ == "__main__":
    if "--selftest" in sys.argv:
        _selftest()
    else:
        print(__doc__)
