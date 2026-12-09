package com.mtolba.printerhubpro.data

import com.mtolba.printerhubpro.model.PrinterProfileEntity
import java.io.File

/**
 * Spec 50.27: writes the three things a person adds to one printer's own profile - a photo of the
 * place, a note, and the room or role - and nothing else. Identity, capabilities, supplies, trays and
 * status stay on the printers row; this class never writes there, so a profile write cannot reset a
 * capability that was just read.
 *
 * The photo arrives as the path the camera saved, which is a file in the app's cache. A cache file does
 * not survive: the system evicts it and the next launch finds a path to nothing. So the photo is copied
 * into [photoDir] first and the copy's path is what the profile stores. When the copy cannot be made
 * the profile is still written with no photo path and the printer stays saved - a photo that failed is
 * a missing photo, never a failed printer.
 *
 * A null argument means "the caller did not provide this", and the stored value is kept; an empty
 * string means the person cleared it, and null is stored. That is what lets a later edit change the
 * room without wiping the photo.
 */
class PrinterProfileWriter(
    private val dao: PrinterProfileDao,
    private val photoDir: File,
    private val now: () -> Long = System::currentTimeMillis
) {

    /**
     * Saves what the person gave for [printerId] and answers the row that was written, or null when
     * there was nothing to write - a blank printer id, or a printer with no note, no room and no photo,
     * which is the same printer as one with no profile at all. An empty profile row would read as
     * "the user filled this in" on any screen that asks whether one exists.
     */
    suspend fun save(
        printerId: String,
        note: String? = null,
        roomOrRole: String? = null,
        placePhotoSource: String? = null
    ): PrinterProfileEntity? {
        if (printerId.isBlank()) return null
        val existing = dao.get(printerId)
        val storedNote = pick(note, existing?.note)
        val storedRoom = pick(roomOrRole, existing?.roomOrRole)
        val storedPhoto = when {
            placePhotoSource == null -> existing?.placePhotoPath
            placePhotoSource.isBlank() -> {
                // The person removed the photo: the copy goes with it, so no file is left behind that
                // nothing points at.
                photoTarget(printerId)?.let { runCatching { it.delete() } }
                null
            }
            else -> copyInto(printerId, placePhotoSource) ?: existing?.placePhotoPath
        }
        if (storedNote == null && storedRoom == null && storedPhoto == null) return null
        val profile = PrinterProfileEntity(
            printerId = printerId,
            placePhotoPath = storedPhoto,
            note = storedNote,
            roomOrRole = storedRoom,
            // The model image is a different fact with its own row field; this writer does not own it
            // and must not drop it.
            modelImagePath = existing?.modelImagePath,
            updatedAt = now()
        )
        dao.upsert(profile)
        return profile
    }

    private fun pick(given: String?, stored: String?): String? = when (given) {
        null -> stored
        else -> given.trim().takeIf { it.isNotEmpty() }
    }

    /** Copies the camera's file into [photoDir] and answers the copy's path, or null when it could not. */
    private fun copyInto(printerId: String, source: String): String? = runCatching {
        val from = File(source)
        if (!from.isFile || from.length() <= 0L) return@runCatching null
        if (!photoDir.isDirectory && !photoDir.mkdirs()) return@runCatching null
        val target = photoTarget(printerId) ?: return@runCatching null
        from.copyTo(target, overwrite = true)
        if (!target.isFile || target.length() <= 0L) {
            runCatching { target.delete() }
            return@runCatching null
        }
        target.absolutePath
    }.getOrNull()

    /**
     * The one file this printer's place photo lives in. The id is filtered down to characters a file
     * name can hold, and an id that filters to nothing still gets a stable name from its hash, so two
     * printers can never land on the same file.
     */
    private fun photoTarget(printerId: String): File? {
        val safe = printerId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(64)
        val name = if (safe.isNotEmpty()) safe else "printer-" + Integer.toHexString(printerId.hashCode())
        return File(photoDir, "$name.jpg")
    }
}
