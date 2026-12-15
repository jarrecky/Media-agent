package com.jarrecky.mediaagent.platform

import android.graphics.Bitmap
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Finds QR codes and barcodes (tickets, boarding passes, vouchers) with Google ML Kit. The
 * model ships inside the app and runs on the phone; nothing is sent anywhere.
 */
class CodeDetector {
    private val scanner by lazy { BarcodeScanning.getClient() }

    suspend fun hasCode(bitmap: Bitmap): Boolean = suspendCancellableCoroutine { cont ->
        scanner.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { codes -> if (cont.isActive) cont.resume(codes.isNotEmpty()) }
            .addOnFailureListener { if (cont.isActive) cont.resume(false) }
    }
}
