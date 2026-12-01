package com.mtolba.printerhubpro.tile

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import com.mtolba.printerhubpro.MainActivity
import com.mtolba.printerhubpro.widget.QuickPrintWidgetProvider

/**
 * Phase 50a (spec 50): Quick Settings tile. Tapping it opens the same Quick
 * Print entry the home-screen widget uses. The tile holds no printer state.
 * Needs a device to verify: add it from the Quick Settings edit screen.
 */
@RequiresApi(Build.VERSION_CODES.N)
class QuickPrintTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    @Suppress("DEPRECATION")
    override fun onClick() {
        super.onClick()
        val intent = Intent(this, MainActivity::class.java).apply {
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
}
