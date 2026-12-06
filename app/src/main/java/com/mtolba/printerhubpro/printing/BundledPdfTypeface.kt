package com.mtolba.printerhubpro.printing

import android.content.Context
import android.graphics.Typeface

/** The same OFL Cairo font shipped with the UI, available to native PDF output. */
object BundledPdfTypeface {
    const val ASSET_PATH = "fonts/Cairo-Regular.ttf"

    /** No silent system-font fallback: a missing bundled asset is a packaging error. */
    fun load(context: Context): Typeface = Typeface.createFromAsset(context.assets, ASSET_PATH)
}
