/*
 * Easy TV Mobile — QR scanning for "Link another device".
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.link

import android.content.Context
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

/**
 * Opens Google's ready-made QR scanner (it handles the camera itself, so Easy TV needs no camera
 * permission) and hands back what the code says, or null if cancelled or unavailable.
 */
object QrScanner {
    const val AVAILABLE = true

    fun scan(context: Context, onResult: (String?) -> Unit) {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build()
        runCatching {
            GmsBarcodeScanning.getClient(context, options).startScan()
                .addOnSuccessListener { onResult(it.rawValue) }
                .addOnCanceledListener { onResult(null) }
                .addOnFailureListener { onResult(null) }
        }.onFailure { onResult(null) }
    }
}
