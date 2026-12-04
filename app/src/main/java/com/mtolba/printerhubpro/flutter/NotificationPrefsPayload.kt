package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.data.NotificationPrefs

/**
 * The getNotificationPrefs / setNotificationPrefs shape, in one place so the read and the write cannot drift.
 * Keys: printerOffline, paperOut, tonerLow, jobCompleted, jobAccepted, jobStarted, jobFailed. All default true
 * (a key that was never written reads as on, same rule as NotificationPrefs).
 * Needs NotificationPrefs.jobAccepted / jobStarted / jobFailed (D32); it does not compile before that lands.
 */
object NotificationPrefsPayload {
    fun toMap(p: NotificationPrefs): Map<String, Boolean> = mapOf(
        FlutterUiBridgeContract.ARG_PRINTER_OFFLINE to p.printerOffline,
        FlutterUiBridgeContract.ARG_PAPER_OUT to p.paperOut,
        FlutterUiBridgeContract.ARG_TONER_LOW to p.tonerLow,
        FlutterUiBridgeContract.ARG_JOB_COMPLETED to p.jobCompleted,
        FlutterUiBridgeContract.ARG_JOB_ACCEPTED to p.jobAccepted,
        FlutterUiBridgeContract.ARG_JOB_STARTED to p.jobStarted,
        FlutterUiBridgeContract.ARG_JOB_FAILED to p.jobFailed
    )

    /** Each argument that is present replaces its value; an absent one keeps [current]'s. */
    fun merge(current: NotificationPrefs, arg: (String) -> Boolean?): NotificationPrefs = current.copy(
        printerOffline = arg(FlutterUiBridgeContract.ARG_PRINTER_OFFLINE) ?: current.printerOffline,
        paperOut = arg(FlutterUiBridgeContract.ARG_PAPER_OUT) ?: current.paperOut,
        tonerLow = arg(FlutterUiBridgeContract.ARG_TONER_LOW) ?: current.tonerLow,
        jobCompleted = arg(FlutterUiBridgeContract.ARG_JOB_COMPLETED) ?: current.jobCompleted,
        jobAccepted = arg(FlutterUiBridgeContract.ARG_JOB_ACCEPTED) ?: current.jobAccepted,
        jobStarted = arg(FlutterUiBridgeContract.ARG_JOB_STARTED) ?: current.jobStarted,
        jobFailed = arg(FlutterUiBridgeContract.ARG_JOB_FAILED) ?: current.jobFailed
    )
}
