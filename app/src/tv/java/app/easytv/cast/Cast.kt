/*
 * Easy TV (TV app) — no casting from a TV, so the cast button is left out.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.cast

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

object Cast {
    const val AVAILABLE = false

    fun stop(context: Context) {}

    @Suppress("UNUSED_PARAMETER")
    @Composable
    fun CastButton(
        title: String,
        url: String,
        live: Boolean,
        positionMs: () -> Long,
        onCasting: (String?) -> Unit,
        modifier: Modifier = Modifier,
    ) {}
}
