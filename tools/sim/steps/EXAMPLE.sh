# Template for a per-scenario steps file. Copy to <scenario>.sh and fill it in from
# the screenshots the collect run produced. Sourced by drive-app.sh with:
#   SIM_HOST   10.0.2.2 (the runner's loopback, seen from the emulator)
#   SIM_PORT   the scenario's IPP port (631 unless the workflow overrides it)
#   step       step <label> <command...>   screenshot, run, screenshot
#
# Everything below is a placeholder with the right shape, not a working flow.
step open-add-printer adb shell input tap 540 1780
step type-address adb shell input text "$SIM_HOST"
step connect adb shell input tap 540 1200
sleep 5
