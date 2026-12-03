package com.mtolba.printerhubpro.camera

data class DiscoveredScanner(val id: String, val name: String)

sealed class ScanSource {
    data class Network(val scanner: DiscoveredScanner) : ScanSource()

    /** The phone camera. It is a source of its own and is never shown as a scanner. */
    object Camera : ScanSource()
}

/** Spec 16.3: a scanner is listed only when it was really discovered. The camera is an alternative, not a stand-in. */
object ScanSources {
    fun list(discovered: List<DiscoveredScanner>, cameraAvailable: Boolean): List<ScanSource> =
        discovered.map { ScanSource.Network(it) } + if (cameraAvailable) listOf(ScanSource.Camera) else emptyList()
}
