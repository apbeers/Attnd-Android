package com.arcu.attnd.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.arcu.attnd.data.ImageLoader

/**
 * Composable for a remote image, loaded by the data layer's [ImageLoader] (memory → disk → network). Shows
 * [placeholder] while loading, on failure, or when [url] is null.
 */
@Composable
fun RemoteImage(
    url: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    maxDimension: Int = 1024,
    placeholder: @Composable () -> Unit = { ImagePlaceholder(Modifier.fillMaxSize()) },
) {
    val bitmap: ImageBitmap? by produceState(
        initialValue = url?.let { ImageLoader.cached(it, maxDimension) }?.asImageBitmap(),
        url,
        maxDimension,
    ) {
        // produceState keeps its value across key changes, so reset it for a new URL first.
        value = url?.let { ImageLoader.cached(it, maxDimension) }?.asImageBitmap()
        if (url != null && value == null) value = ImageLoader.load(url, maxDimension)?.asImageBitmap()
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        val image = bitmap
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = contentDescription,
                contentScale = contentScale,
                modifier = Modifier.matchParentSize(),
            )
        } else {
            placeholder()
        }
    }
}

@Composable
fun ImagePlaceholder(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.Image, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
