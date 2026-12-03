#!/usr/bin/env bash
# out-of-range-values - NOT WRITTEN YET. This is the shape of the file, not a working flow.
#
# Selectors, not coordinates: the collect run saved ui-selectors.txt next to this
# scenario's screenshots, listing every text, content-desc and resource-id on the
# first screen. Read that, then write steps like:
#
#   step open-add-printer tap_text "Add printer"
#   step type-address     adb shell input text "$SIM_HOST"
#   step connect          tap_text "Connect"
#   step wait-connected   wait_text "Connected"
#
# A coordinate (tap_xy) is a last resort and refuses to run without
# --allow-coordinates, because it only means anything on the pinned device profile.
. "$LIB"

shot "01-after-launch"
blocked "steps not written: ui-selectors.txt lists what this screen offers"
