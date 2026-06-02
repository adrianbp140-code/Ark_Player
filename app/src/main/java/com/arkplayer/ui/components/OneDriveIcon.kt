package com.arkplayer.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp




val OneDriveIcon: ImageVector
    get() {
        if (_oneDriveIcon != null) return _oneDriveIcon!!
        _oneDriveIcon = ImageVector.Builder(
            name = "OneDriveIcon",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {

            path(fill = SolidColor(Color.White)) {
                moveTo(16.5f, 13f)
                curveTo(16.5f, 10.79f, 14.71f, 9f, 12.5f, 9f)
                curveTo(11.16f, 9f, 9.97f, 9.66f, 9.25f, 10.67f)
                curveTo(8.53f, 10.25f, 7.7f, 10f, 6.82f, 10f)
                curveTo(4.71f, 10f, 3f, 11.71f, 3f, 13.82f)
                curveTo(3f, 15.93f, 4.71f, 17.64f, 6.82f, 17.64f)
                horizontalLineTo(16.5f)
                curveTo(18.99f, 17.64f, 21f, 15.63f, 21f, 13.14f)
                curveTo(21f, 10.65f, 18.99f, 11f, 16.5f, 13f)
                close()
            }

            path(fill = SolidColor(Color.White)) {
                moveTo(21.5f, 16f)
                curveTo(21.5f, 14.34f, 20.16f, 13f, 18.5f, 13f)
                curveTo(18.11f, 13f, 17.74f, 13.08f, 17.4f, 13.22f)
                curveTo(16.89f, 11.36f, 15.22f, 10f, 13.23f, 10f)
                curveTo(11.45f, 10f, 9.94f, 11.02f, 9.24f, 12.51f)
                curveTo(8.83f, 12.25f, 8.36f, 12.11f, 7.84f, 12.11f)
                curveTo(6.27f, 12.11f, 5f, 13.38f, 5f, 14.95f)
                curveTo(5f, 16.52f, 6.27f, 17.79f, 7.84f, 17.79f)
                horizontalLineTo(19.92f)
                curveTo(21.5f, 17.79f, 22.79f, 16.5f, 22.79f, 14.92f)
                curveTo(22.79f, 14.92f, 22.0f, 15.0f, 21.5f, 16f)
                close()
            }
        }.build()
        return _oneDriveIcon!!
    }

private var _oneDriveIcon: ImageVector? = null
