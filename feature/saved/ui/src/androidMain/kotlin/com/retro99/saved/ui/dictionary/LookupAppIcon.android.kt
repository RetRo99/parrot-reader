package com.retro99.saved.ui.dictionary

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext

@Composable
internal actual fun LookupAppIcon(targetId: String, modifier: Modifier) {
    val context = LocalContext.current
    val px = with(LocalDensity.current) { 28.dp.roundToPx() }
    // Decoded off the main thread, once per package and size, at the size it is drawn.
    val icon by produceState<ImageBitmap?>(null, targetId, px) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                val pkg = ComponentName.unflattenFromString(targetId.substringAfter(':', ""))!!.packageName
                val drawable = context.packageManager.getApplicationIcon(pkg)
                val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
                drawable.setBounds(0, 0, px, px)
                drawable.draw(Canvas(bitmap))
                bitmap.asImageBitmap()
            }.getOrNull()
        }
    }
    icon?.let { Image(it, null, modifier) } ?: Box(modifier)
}
