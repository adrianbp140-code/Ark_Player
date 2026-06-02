package com.arkplayer.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp





val GoogleIcon: ImageVector
    get() {
        if (_googleIcon != null) return _googleIcon!!
        _googleIcon = ImageVector.Builder(
            name = "GoogleIcon",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(fill = SolidColor(Color.White)) {
                moveTo(22.56f, 12.25f)
                curveTo(22.56f, 11.47f, 22.49f, 10.72f, 22.36f, 10f)
                horizontalLineTo(12f)
                verticalLineTo(14.26f)
                horizontalLineTo(17.92f)
                curveTo(17.67f, 15.63f, 16.91f, 16.79f, 15.75f, 17.58f)
                verticalLineTo(20.33f)
                horizontalLineTo(19.25f)
                curveTo(21.31f, 18.43f, 22.56f, 15.6f, 22.56f, 12.25f)
                close()
                moveTo(12f, 23f)
                curveTo(14.97f, 23f, 17.46f, 22.01f, 19.25f, 20.33f)
                lineTo(15.75f, 17.58f)
                curveTo(14.78f, 18.23f, 13.52f, 18.63f, 12f, 18.63f)
                curveTo(9.13f, 18.63f, 6.71f, 16.69f, 5.84f, 14.1f)
                horizontalLineTo(2.21f)
                verticalLineTo(16.91f)
                curveTo(4.03f, 20.52f, 7.74f, 23f, 12f, 23f)
                close()
                moveTo(5.84f, 14.1f)
                curveTo(5.62f, 13.43f, 5.49f, 12.72f, 5.49f, 12f)
                curveTo(5.49f, 11.28f, 5.62f, 10.57f, 5.84f, 9.9f)
                verticalLineTo(7.09f)
                horizontalLineTo(2.21f)
                curveTo(1.47f, 8.56f, 1.05f, 10.23f, 1.05f, 12f)
                curveTo(1.05f, 13.77f, 1.47f, 15.44f, 2.21f, 16.91f)
                lineTo(5.84f, 14.1f)
                close()
                moveTo(12f, 5.38f)
                curveTo(13.62f, 5.38f, 15.06f, 5.94f, 16.2f, 7.03f)
                lineTo(19.33f, 3.89f)
                curveTo(17.45f, 2.14f, 14.96f, 1.11f, 12f, 1.11f)
                curveTo(7.74f, 1.11f, 4.03f, 3.59f, 2.21f, 7.09f)
                lineTo(5.84f, 9.9f)
                curveTo(6.71f, 7.31f, 9.13f, 5.38f, 12f, 5.38f)
                close()
            }
        }.build()
        return _googleIcon!!
    }

private var _googleIcon: ImageVector? = null
