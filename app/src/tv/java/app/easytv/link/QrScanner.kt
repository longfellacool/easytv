/*
 * Easy TV (TV app) — TVs have no camera, so linking uses the access number instead.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.link

import android.content.Context

object QrScanner {
    const val AVAILABLE = false

    fun scan(context: Context, onResult: (String?) -> Unit) = onResult(null)
}
