package com.cinexdr

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.asComposeShader
import androidx.compose.ui.graphics.asSkiaBitmap
import coil3.Image
import coil3.request.ImageRequest
import coil3.toBitmap

actual fun Image.asSoftwareBitmap(): ImageBitmap = toBitmap().asComposeImageBitmap()
actual fun ImageBitmap.uploaded() = this
actual fun ImageRequest.Builder.software() = this
actual fun ImageRequest.Builder.lean() = this
actual fun pictureShader(bitmap: ImageBitmap, matrix: androidx.compose.ui.graphics.Matrix): androidx.compose.ui.graphics.Shader {
    val v = matrix.values
    return org.jetbrains.skia.Image.makeFromBitmap(bitmap.asSkiaBitmap()).makeShader(
        org.jetbrains.skia.FilterTileMode.CLAMP, org.jetbrains.skia.FilterTileMode.CLAMP, org.jetbrains.skia.SamplingMode.MITCHELL,
        org.jetbrains.skia.Matrix33(v[0], 0f, v[12], 0f, v[5], v[13], 0f, 0f, 1f),
    ).asComposeShader()
}
