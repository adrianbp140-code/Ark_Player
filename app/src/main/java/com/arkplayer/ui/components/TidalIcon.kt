package com.arkplayer.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp




val TidalIcon: ImageVector
    get() {
        if (_tidalIcon != null) return _tidalIcon!!
        _tidalIcon = ImageVector.Builder(
            name = "TidalIcon",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {

            path(fill = SolidColor(Color.White)) {
                moveTo(4f, 6f)
                lineTo(8f, 10f)
                lineTo(4f, 14f)
                lineTo(0f, 10f)
                close()
            }

            path(fill = SolidColor(Color.White)) {
                moveTo(12f, 6f)
                lineTo(16f, 10f)
                lineTo(12f, 14f)
                lineTo(8f, 10f)
                close()
            }

            path(fill = SolidColor(Color.White)) {
                moveTo(20f, 6f)
                lineTo(24f, 10f)
                lineTo(20f, 14f)
                lineTo(16f, 10f)
                close()
            }

            path(fill = SolidColor(Color.White)) {
                moveTo(12f, 14f)
                lineTo(16f, 18f)
                lineTo(12f, 22f)
                lineTo(8f, 18f)
                close()
            }
        }.build()
        return _tidalIcon!!
    }

private var _tidalIcon: ImageVector? = null
