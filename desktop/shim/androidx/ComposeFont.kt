package androidx.compose.ui.text.font

import android.content.res.AssetManager

fun Font(path: String, assets: AssetManager, weight: FontWeight = FontWeight.Normal): Font =
    androidx.compose.ui.text.platform.Font(assets.file(path), weight)
