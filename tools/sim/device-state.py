#!/usr/bin/env python3
"""Ask the simulated printer what it holds, in its own words.

The job scenario needs the device's answer beside the app's journal at every poll:
an app whose journal says PRINTING while the device has never seen the job is the
defect this scenario exists to make visible, and only the device can settle it.

    device-state.py <host> <port> [job-id]

One line on stdout: printer-state=<name> job=<id>:<state>, or job=<id>:absent when
the device answers but does not hold that job. Exit 2 when the device does not
answer at all, so "no answer" and "no job" stay different answers - the same rule
the app is held to.
"""

import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
# The simulator package sits beside this file, in tools/printer-sim; the step may run from any cwd.
sys.path.insert(0, os.path.join(HERE, "..", "printer-sim"))

from tolbaprint_sim import ipp as ipp_mod
from tolbaprint_sim.clients import IppClient

# IPP job-state and printer-state enums (RFC 8011 5.3.7, 5.4.11), named rather than
# numbered so a poll line reads as a sentence.
JOB_STATES = {3: "pending", 4: "pending-held", 5: "processing",
              6: "processing-stopped", 7: "canceled", 8: "aborted", 9: "completed"}
PRINTER_STATES = {3: "idle", 4: "processing", 5: "stopped"}


def main(argv):
    host = argv[1] if len(argv) > 1 else "127.0.0.1"
    port = int(argv[2]) if len(argv) > 2 else 631
    job_id = (argv[3] if len(argv) > 3 else "").strip()
    client = IppClient(host, port, timeout=4.0)
    try:
        _, _, payload = client.get_printer_attributes(["printer-state"])
        printer = ipp_mod.parse_response(payload)
        pstate = printer.get("printer-state")
    except Exception as exc:  # a device that does not answer is itself an answer
        print("device: no answer (%s)" % exc)
        return 2
    line = "printer-state=%s" % PRINTER_STATES.get(pstate, pstate)
    if job_id.isdigit():
        try:
            _, _, payload = client.get_job_attributes(int(job_id))
            answer = ipp_mod.parse_response(payload)
            state = answer.get("job-state")
            if state is None:
                line += " job=%s:absent" % job_id
            else:
                line += " job=%s:%s" % (job_id, JOB_STATES.get(state, state))
        except Exception as exc:
            line += " job=%s:unreadable (%s)" % (job_id, exc)
    else:
        line += " job=none (the journal has written no printer job id yet)"
    print(line)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
