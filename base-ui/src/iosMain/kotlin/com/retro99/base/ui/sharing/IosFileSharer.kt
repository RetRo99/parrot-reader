package com.retro99.base.ui.sharing

import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Photos.PHAccessLevelAddOnly
import platform.Photos.PHAssetCreationRequest
import platform.Photos.PHAssetResourceCreationOptions
import platform.Photos.PHAssetResourceTypePhoto
import platform.Photos.PHAuthorizationStatusAuthorized
import platform.Photos.PHAuthorizationStatusLimited
import platform.Photos.PHPhotoLibrary
import platform.Foundation.NSString
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Foundation.writeToFile
import platform.Foundation.NSURL
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.popoverPresentationController

/**
 * iOS implementation of FileSharer.
 * Uses UIActivityViewController to share files.
 */
class IosFileSharer : FileSharer {

    override fun shareFile(filePath: String, mimeType: String, title: String?) {
        val fileManager = NSFileManager.defaultManager
        check(fileManager.fileExistsAtPath(filePath)) { "Diagnostic log file is unavailable" }
        present(listOf(NSURL.fileURLWithPath(filePath)))
    }

    /** The share sheet (Save to Files is in it); [onFinished] runs when the sheet closes, so the file outlives it. */
    override fun saveFileAs(fileName: String, filePath: String, mimeType: String, title: String?, onFinished: (saved: Boolean) -> Unit) {
        check(NSFileManager.defaultManager.fileExistsAtPath(filePath)) { "The file to save is unavailable" }
        present(listOf(NSURL.fileURLWithPath(filePath)), onFinished)
    }

    override fun shareText(text: String, title: String?) {
        present(listOf(text))
    }

    @OptIn(kotlinx.cinterop.BetaInteropApi::class)
    override fun shareTextAsFile(fileName: String, text: String, mimeType: String, title: String?) {
        val path = NSTemporaryDirectory() + fileName
        val data = NSString.create(string = text).dataUsingEncoding(NSUTF8StringEncoding)
            ?: error("Export could not be encoded")
        check(data.writeToFile(path, atomically = true)) { "Export could not be written" }
        shareFile(path, mimeType, title)
    }

    /** Photos with add-only access: iOS asks once (NSPhotoLibraryAddUsageDescription). */
    override suspend fun saveImage(fileName: String, png: ByteArray) {
        val granted = suspendCoroutine { done ->
            PHPhotoLibrary.requestAuthorizationForAccessLevel(PHAccessLevelAddOnly) { status ->
                done.resume(status == PHAuthorizationStatusAuthorized || status == PHAuthorizationStatusLimited)
            }
        }
        check(granted) { "Photos access refused" }
        val data = png.toNSData()
        val saved = suspendCoroutine { done ->
            PHPhotoLibrary.sharedPhotoLibrary().performChanges({
                val options = PHAssetResourceCreationOptions().apply { originalFilename = fileName }
                PHAssetCreationRequest.creationRequestForAsset().addResourceWithType(PHAssetResourceTypePhoto, data, options)
            }) { success, _ -> done.resume(success) }
        }
        check(saved) { "Photos did not take $fileName" }
    }

    override fun shareImage(fileName: String, png: ByteArray, text: String, title: String?) {
        val path = NSTemporaryDirectory() + fileName
        check(png.toNSData().writeToFile(path, atomically = true)) { "Image could not be written" }
        present(listOf(NSURL.fileURLWithPath(path), text))
    }

    @OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)
    private fun ByteArray.toNSData(): NSData = usePinned { pinned ->
        NSData.create(bytes = pinned.addressOf(0), length = size.toULong())
    }

    @OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
    private fun present(items: List<Any>, onFinished: ((completed: Boolean) -> Unit)? = null) {
        val activityViewController = UIActivityViewController(
            activityItems = items,
            applicationActivities = null,
        )
        // Called when the sheet is dismissed, with whether an activity (Save to Files, a share) completed.
        if (onFinished != null) activityViewController.completionWithItemsHandler = { _, completed, _, _ -> onFinished(completed) }

        // Get the root view controller to present from.
        val rootViewController = UIApplication.sharedApplication.keyWindow?.rootViewController
            ?: error("Share presentation is unavailable")
        activityViewController.popoverPresentationController?.let { popover ->
            val source = checkNotNull(rootViewController.view)
            popover.sourceView = source
            popover.sourceRect = source.bounds
        }
        rootViewController.presentViewController(
            activityViewController,
            animated = true,
            completion = null,
        )
    }
}
