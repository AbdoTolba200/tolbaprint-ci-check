package com.mtolba.printerhubpro.tile

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import com.mtolba.printerhubpro.FlutterFrontendActivity
import com.mtolba.printerhubpro.R
import com.mtolba.printerhubpro.data.AppDatabase
import com.mtolba.printerhubpro.widget.QuickPrintWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

/**
 * Phase 50a (spec 50, row 50.54): the Quick Settings tile. Tapping it opens the same Quick Print
 * entry the home-screen widget uses, and the tile itself shows the default printer's state: which
 * printer it speaks for, and what that printer's stored state says (online, busy, degraded,
 * unreachable, not reported).
 *
 * The state is read from the app's own printer rows — [com.mtolba.printerhubpro.data.PrinterDao],
 * which every probe, print and status sync writes — so the tile follows the same truth the screens
 * show instead of keeping a second copy that could drift. The Room flow below re-paints the tile on
 * every write while it is being shown, and [requestRefresh] asks the system to re-bind it for a
 * change that happened while nothing was listening.
 *
 * Which state a case gets is [QuickPrintTile]'s decision, not this class's; this class only paints
 * it. Needs a device to verify: add it from the Quick Settings edit screen.
 */
@RequiresApi(Build.VERSION_CODES.N)
class QuickPrintTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var listening: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        listening?.cancel()
        listening = scope.launch {
            AppDatabase.get(applicationContext).printerDao().observeAll()
                // A printer list we could not read is not "no printers": the tile says so.
                .catch { paint(QuickPrintTile.unreadable()) }
                .collect { printers -> paint(QuickPrintTile.snapshotFor(printers)) }
        }
    }

    override fun onStopListening() {
        listening?.cancel()
        listening = null
        super.onStopListening()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onTileAdded() {
        super.onTileAdded()
        // A freshly added tile is shown before the panel is closed again; make it read state now.
        requestRefresh(this)
    }

    private fun paint(snapshot: QuickPrintTileSnapshot) {
        val tile = qsTile ?: return
        tile.state = QuickPrintTile.tileStateFor(snapshot.status)
        tile.label = snapshot.printerName.ifEmpty { getString(R.string.shortcut_quick_print_short_label) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitleFor(snapshot)
        }
        tile.updateTile()
    }

    /** "<printer> · <what is true>", or just what is true when the tile names no printer. */
    private fun subtitleFor(snapshot: QuickPrintTileSnapshot): String {
        val fact = getString(
            when (snapshot.reason) {
                QuickPrintTileReason.ONLINE -> R.string.tile_state_online
                QuickPrintTileReason.BUSY -> R.string.tile_state_busy
                QuickPrintTileReason.DEGRADED -> R.string.tile_state_degraded
                QuickPrintTileReason.OFFLINE -> R.string.tile_state_offline
                QuickPrintTileReason.STATE_NOT_REPORTED -> R.string.tile_state_not_reported
                QuickPrintTileReason.STATE_UNSUPPORTED -> R.string.tile_state_unsupported
                QuickPrintTileReason.STATE_UNKNOWN -> R.string.tile_state_unknown
                QuickPrintTileReason.NO_DEFAULT_PRINTER -> R.string.tile_no_default_printer
                QuickPrintTileReason.NO_PRINTERS -> R.string.tile_no_printers
                QuickPrintTileReason.STATE_UNREADABLE -> R.string.tile_state_unreadable
                // 50.53: the printer told us why, so the tile says why. The reason names the fact, not the words.
                QuickPrintTileReason.NEEDS_ATTENTION ->
                    conditionStringRes(snapshot.condition) ?: R.string.tile_condition_error
            }
        )
        return if (snapshot.printerName.isEmpty()) fact else "${snapshot.printerName} · $fact"
    }

    @Suppress("DEPRECATION")
    override fun onClick() {
        super.onClick()
        val intent = Intent(this, FlutterFrontendActivity::class.java).apply {
            action = QuickPrintWidgetProvider.ACTION_QUICK_PRINT
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        if (Build.VERSION.SDK_INT >= 34) {
            val pending = PendingIntent.getActivity(
                this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pending)
        } else {
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        /**
         * Asks the system to bind the tile so it re-reads printer state. The tile re-reads every
         * time it is shown anyway, so this only makes a tile follow a change that happened while
         * nothing was listening (for example a new default printer).
         */
        fun requestRefresh(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
            runCatching {
                TileService.requestListeningState(
                    context,
                    ComponentName(context, QuickPrintTileService::class.java)
                )
            }
        }
    }
}
