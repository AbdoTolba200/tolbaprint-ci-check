#!/usr/bin/env python3
"""Read and act on the app's accessibility tree, so steps match text instead of pixels.

    ui.py dump                      save the tree, list what can be selected
    ui.py semantics                 exit 0 if the tree has anything usable in it
    ui.py tap-text "Add printer"
    ui.py tap-desc "printer_row_2"
    ui.py tap-id "com.mtolba.printerhubpro:id/connect"
    ui.py wait-text "Connected" --timeout 20
    ui.py has-text "No paper"

Exit codes: 0 the selector matched (and the tap was sent), 3 nothing matched,
4 the tree could not be read at all. Nothing here ever falls back to a guess.

A Flutter app only publishes its semantics tree when the device has an
accessibility service enabled, so on a device where semantics is off this
returns one bare FlutterView node and every selector misses. That is reported as
"no usable nodes", never as a missing widget.
"""

import argparse
import os
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

ADB = os.environ.get("ADB", "adb")
SERIAL = os.environ.get("SERIAL", "")
ARTIFACTS = os.environ.get("ARTIFACTS", ".")

BOUNDS = re.compile(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")


def adb(*args, timeout=60):
    command = [ADB] + (["-s", SERIAL] if SERIAL else []) + list(args)
    try:
        done = subprocess.run(command, capture_output=True, text=True, timeout=timeout)
    except subprocess.TimeoutExpired:
        return 124, "timed out: %s" % " ".join(command)
    return done.returncode, (done.stdout or "") + (done.stderr or "")


def read_tree():
    """Return the parsed tree, or None with a reason."""
    rc, output = adb("shell", "uiautomator", "dump", "/sdcard/ui.xml", timeout=60)
    if "dumped" not in output.lower():
        return None, "uiautomator dump said: %s" % output.strip()[:300]
    rc, xml_text = adb("shell", "cat", "/sdcard/ui.xml", timeout=60)
    start = xml_text.find("<?xml")
    if start < 0:
        start = xml_text.find("<hierarchy")
    if start < 0:
        return None, "no XML in the dump: %s" % xml_text.strip()[:300]
    end = xml_text.rfind(">")
    try:
        return ET.fromstring(xml_text[start:end + 1]), None
    except ET.ParseError as exc:
        return None, "could not parse the dump: %s" % exc


def nodes(root):
    return list(root.iter("node"))


def describe(node):
    return {
        "text": (node.get("text") or "").strip(),
        "desc": (node.get("content-desc") or "").strip(),
        "id": (node.get("resource-id") or "").strip(),
        "class": (node.get("class") or "").strip(),
        "clickable": node.get("clickable") == "true",
        # Which node holds focus. "the field still has focus after typing" was a guess in every
        # report that said it; the tree carries the fact and the selectors line now keeps it.
        "focused": node.get("focused") == "true",
        "bounds": node.get("bounds") or "",
    }


def parents(root):
    """element -> its parent element, so a tap can tell whether a clickable widget contains it."""
    return {child: parent for parent in root.iter() for child in parent}


def clickable_target(elem, parent_of):
    """The element whose centre should be tapped for this match, or None if nothing can take a tap.

    A tap only means something where a clickable widget receives it. Two cases are legitimate and
    one is not:
      * the node itself is clickable - tap it;
      * an ancestor is clickable (a ListTile's Text, a label inside a button) - tapping the matched
        node's own centre lands inside that widget, so it works;
      * a clickable descendant (a Semantics container wrapping a text field) - tap the field.
    If none of the three holds, the match is a sentence, not a control, and the caller must refuse
    rather than tap it. Run 44 tapped a subtitle because it contained the words "IP or hostname".
    """
    def enabled(e):
        return e.get("enabled", "true") != "false"

    if elem.get("clickable") == "true" and enabled(elem):
        return elem
    parent = parent_of.get(elem)
    while parent is not None:
        if parent.get("clickable") == "true" and enabled(parent):
            return elem  # its own centre is inside the clickable ancestor
        parent = parent_of.get(parent)
    stack = list(elem)
    while stack:
        child = stack.pop(0)
        if child.get("clickable") == "true" and enabled(child):
            return child
        stack.extend(list(child))
    return None


def tree_index(root):
    """(node_list, elem_for, parent_of) for one dump: the dicts a selector matches, and the
    elements they came from, so a tap can ask what actually takes it."""
    if root is None:
        return [], {}, {}
    elements = nodes(root)
    node_list = [describe(e) for e in elements]
    return node_list, {id(d): e for e, d in zip(elements, node_list)}, parents(root)


def usable(node_list):
    """A tree with real widgets, not just the FlutterView shell."""
    return [n for n in node_list if n["text"] or n["desc"] or n["id"]]


def _hit(have, value, exact):
    if not have:
        return False
    return (have == value) if exact else (value.lower() in have.lower())


def match(node_list, text=None, desc=None, resource_id=None, exact=False):
    """Nodes matching a selector.

    A text selector looks at text values first, and only when no node has the text
    does it fall back to the content description. Two reasons for that order:

    * a build that publishes its strings as content-desc (Flutter does; every dump at
      ad4ed689 has text="" and the words in content-desc) is still selectable with the
      same tap_text / has_text / wait_text calls a steps file already uses;
    * a steps file written against a build that publishes text keeps behaving exactly
      as before, because a real text match still wins and is still found first in tree
      order.

    A description selector is unchanged: it matches descriptions only.
    """
    hits = []
    for node in node_list:
        for value, field in ((text, "text"), (desc, "desc"), (resource_id, "id")):
            if not value:
                continue
            if _hit(node[field], value, exact):
                hits.append(node)
                break
    if not hits and text:
        hits = [node for node in node_list if _hit(node["desc"], text, exact)]
    return hits


def center(node):
    found = BOUNDS.match(node["bounds"])
    if not found:
        return None
    x1, y1, x2, y2 = (int(g) for g in found.groups())
    return (x1 + x2) // 2, (y1 + y2) // 2


def report_tree(node_list, save=None, selectors=None):
    """Save the dump and the list of things a steps file could select on."""
    rows = []
    for node in node_list:
        # A clickable node with no text, no description and no id is still a control a person can tap,
        # and dropping it made the harness blind to one class of them: run 49130591482's setup screen
        # draws two 48x48 copies buttons whose only name is a tooltip, which Android carries as
        # tooltipText and this dump does not read. They were on the screen, tappable, and absent from
        # every selector file, so the reach reported "no increment or decrement button anywhere in that
        # band" about nodes it had thrown away. Keep them: they have no name to select by, and they
        # still belong in the evidence.
        if not (node["text"] or node["desc"] or node["id"]) and not node.get("clickable"):
            continue
        rows.append(node)
    if selectors:
        with open(selectors, "w", encoding="utf-8") as handle:
            handle.write("# selectors visible in this screen, in tree order\n")
            handle.write("# use: ui tap-text \"<text>\"  |  ui tap-desc \"<desc>\"  |  "
                         "ui tap-id \"<id>\"\n")
            for node in rows:
                handle.write("text=%r desc=%r id=%r clickable=%s bounds=%s focused=%s\n"
                             % (node["text"], node["desc"], node["id"],
                                node["clickable"], node["bounds"], node["focused"]))
    if save:
        rc, xml_text = adb("shell", "cat", "/sdcard/ui.xml", timeout=60)
        with open(save, "w", encoding="utf-8") as handle:
            handle.write(xml_text)
    print("%d nodes, %d with a text, description or id" % (len(node_list), len(rows)))
    for node in rows[:40]:
        print("  text=%-40r desc=%-28r id=%r" % (node["text"][:40], node["desc"][:28],
                                                 node["id"][:60]))
    return rows


def main(argv=None):
    parser = argparse.ArgumentParser()
    parser.add_argument("action", choices=("dump", "semantics", "tap-text", "tap-desc",
                                           "tap-id", "wait-text", "has-text", "tap-xy",
                                           "tap-class", "has-class"))
    parser.add_argument("value", nargs="?")
    parser.add_argument("y", nargs="?")
    parser.add_argument("--timeout", type=float, default=15.0)
    parser.add_argument("--exact", action="store_true")
    parser.add_argument("--index", type=int, default=0,
                        help="which matching node to use, in tree order (default 0)")
    parser.add_argument("--save", help="write the raw dump here")
    parser.add_argument("--selectors", help="write the selector list here")
    args = parser.parse_args(argv)

    if args.action == "tap-xy":
        # The fallback, and only that. A coordinate only means anything on the
        # exact device profile it was taken from.
        if os.environ.get("ALLOW_COORDS") != "1":
            print("refusing a raw coordinate tap: run with --allow-coordinates and a "
                  "pinned device profile, or write the step with a selector", file=sys.stderr)
            return 4
        if not (args.value and args.y):
            print("tap-xy needs x and y", file=sys.stderr)
            return 4
        rc, output = adb("shell", "input", "tap", args.value, args.y)
        print(output.strip())
        return rc

    root, error = read_tree()
    # A wait is allowed to start while the screen is mid-transition. Run 44 lost the share card
    # exactly here: uiautomator refused a dump during the app's cold start, wait-text returned 4 at
    # once, and the step reported "the file name is not on screen" eight seconds after a share the
    # log shows landing. Only the tap and dump actions fail immediately; a wait keeps trying until
    # its deadline.
    if root is None and args.action != "wait-text":
        print("could not read the accessibility tree: %s" % error, file=sys.stderr)
        return 4
    node_list, elem_for, parent_of = tree_index(root)
    good = usable(node_list)

    if args.action == "dump":
        report_tree(node_list, args.save, args.selectors)
        return 0

    if args.action == "semantics":
        if len(good) >= 2:
            print("semantics on: %d usable nodes" % len(good))
            return 0
        print("semantics off: the dump has %d node(s) and none with text, description "
              "or id, which is the FlutterView shell with no semantics tree. No "
              "accessibility service is enabled on this device, so selectors cannot "
              "work here." % len(node_list), file=sys.stderr)
        return 3

    if args.action in ("tap-class", "has-class"):
        # A class selector, for the widgets the app gives no label. Run 44 measured why it is
        # needed: the manual-add form's five text fields are in the tree as
        # android.widget.EditText with empty text and empty content-desc, so no text selector can
        # reach them. This matches the class over the whole tree, not just the nodes that carry a
        # text, because a field with no label is exactly the node that filter drops.
        if not args.value:
            print("%s needs a value" % args.action, file=sys.stderr)
            return 4
        hits = [n for n in node_list if args.value.lower() in n["class"].lower()]
        if args.index >= len(hits) or args.index < 0:
            print("no node with class matching %r at index %d; the tree has %d such nodes. %s"
                  % (args.value, args.index, len(hits),
                     "See the selectors file." if hits else ""), file=sys.stderr)
            return 3
        node = hits[args.index]
        if args.action == "has-class":
            print("found: class=%r text=%r desc=%r" % (node["class"], node["text"], node["desc"]))
            return 0
        target = clickable_target(elem_for[id(node)], parent_of)
        if target is None:
            print("matched a node that cannot be tapped: %s #%d (%r) at %s, and nothing clickable "
                  "inside or around it" % (node["class"], args.index, node["text"] or node["desc"],
                                           node["bounds"]), file=sys.stderr)
            return 5
        point = center(describe(target))
        if not point:
            print("matched a node with no usable bounds: %s" % node, file=sys.stderr)
            return 3
        rc, output = adb("shell", "input", "tap", str(point[0]), str(point[1]))
        print("tapped %s #%d at %s,%s" % (node["class"], args.index, point[0], point[1]))
        return rc

    field = {"tap-text": "text", "tap-desc": "desc", "tap-id": "id",
             "wait-text": "text", "has-text": "text"}[args.action]
    if not args.value:
        print("%s needs a value" % args.action, file=sys.stderr)
        return 4

    import time
    deadline = time.time() + (args.timeout if args.action == "wait-text" else 0)
    while True:
        hits = match(good, exact=args.exact, **{field: args.value})
        if hits:
            break
        if time.time() >= deadline:
            print("no node with %s matching %r. %s"
                  % (field, args.value,
                     "The screen has %d selectable nodes; see the selectors file."
                     % len(good) if good else
                     "The tree has no usable nodes at all: semantics is off."),
                  file=sys.stderr)
            return 3
        time.sleep(1.0)
        root, error = read_tree()
        if root is None:
            # Still nothing to read: keep waiting, and only give up at the deadline.
            if time.time() >= deadline:
                print("could not read the tree while waiting: %s" % error, file=sys.stderr)
                return 4
            continue
        node_list, elem_for, parent_of = tree_index(root)
        good = usable(node_list)

    # A tap only means something on a node that takes taps. Run 44 tapped the subtitle
    # "Add a printer manually / Enter an IP or hostname, protocol and port" because it contains the
    # words "IP or hostname", and the field it was meant to focus never got the focus - the same
    # shape as run 40's "Printers" inside "Discover printers". A clickable match wins; the old
    # behaviour is kept as the fallback so nothing that worked before stops working.
    clickable = [n for n in hits if n["clickable"]]
    if clickable:
        hits = clickable
    node = hits[args.index] if args.action != "has-text" and args.index < len(hits) else hits[0]
    if args.action == "has-text":
        print("found: text=%r desc=%r" % (node["text"], node["desc"]))
        return 0
    target = clickable_target(elem_for[id(node)], parent_of)
    if target is None:
        print("matched a node that cannot be tapped: %r at %s, and nothing clickable inside or "
              "around it. A label that sits inside a sentence is not a control - find the widget "
              "that takes the tap, or tap it by class." % (node["text"] or node["desc"],
                                                            node["bounds"]), file=sys.stderr)
        return 5
    point = center(describe(target))
    if not point:
        print("matched a node with no usable bounds: %s" % node, file=sys.stderr)
        return 3
    rc, output = adb("shell", "input", "tap", str(point[0]), str(point[1]))
    print("tapped %r at %s,%s" % (node["text"] or node["desc"], point[0], point[1]))
    return rc


if __name__ == "__main__":
    sys.exit(main())
