package com.mtolba.printerhubpro.model

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Spec 2.6 / 50.27: the independent Printer Profile of one device, keyed by printer id.
 *
 * It holds only what the user or the app ADDS and what has no column of its own: the place photo, a note, the
 * room or role (spec.txt:1044), and the model image path (spec.txt:225). Identity, capabilities, supplies, trays,
 * status and confidence already live on the printers row and are not copied here, so they cannot drift.
 *
 * Every field is nullable, and null means "not provided". Nothing is back-filled from printers.notes,
 * printers.locationHint or printers.deviceImageHint, which stay where they are. From 50.27 on, [note] and
 * [roomOrRole] are the source of truth for the note and the room or role. Like printer_tls_pins, this is its
 * own table, so a REPLACE write on the printers row never resets it.
 */
@Entity(tableName = "printer_profiles")
data class PrinterProfileEntity(
    @PrimaryKey val printerId: String,
    val placePhotoPath: String? = null,
    val note: String? = null,
    val roomOrRole: String? = null,
    val modelImagePath: String? = null,
    val updatedAt: Long
)
