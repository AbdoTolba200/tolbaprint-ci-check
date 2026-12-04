package com.mtolba.printerhubpro.model

import androidx.room.Entity

/**
 * Spec 42.2: the certificate fingerprint a user explicitly trusted, stored in the printer's profile.
 *
 * This is its own table keyed by [printerId] and not a column on `printers` on purpose: the printers row is
 * written with REPLACE from the scan and refresh paths, using a freshly built PrinterDevice. A pin column
 * would be reset by any of those writes, and a dropped pin means the printer accepts any certificate. This
 * table is never touched by a printers write. It is removed with the printer (see PrinterRepository.deletePrinter).
 *
 * [hostPort] is TlsPinStore.key(host, port), so a pin stays comparable per host and port. [fingerprint] is the
 * normalised SHA-256 (64 lowercase hex characters).
 */
@Entity(tableName = "printer_tls_pins", primaryKeys = ["printerId", "hostPort"])
data class PrinterTlsPinEntity(
    val printerId: String,
    val hostPort: String,
    val fingerprint: String
)
