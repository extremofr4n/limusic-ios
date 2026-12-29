package com.simohypers.limusic.ui.icon

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

@Suppress("CheckReturnValue")
val LimusicIcons.AirPlay: ImageVector
  get() {
    if (_AirPlay != null) {
      return _AirPlay!!
    }
    _AirPlay =
      ImageVector.Builder(
          name = "AirPlay",
          defaultWidth = 24.dp,
          defaultHeight = 24.dp,
          viewportWidth = 24f,
          viewportHeight = 24f,
        )
        .apply {
          path(
            fill = SolidColor(Color.Black),
            fillAlpha = 1f,
            stroke = null,
            strokeAlpha = 1f,
            strokeLineWidth = 1f,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Bevel,
            strokeLineMiter = 1f,
            pathFillType = PathFillType.Companion.NonZero,
          ) {
            moveTo(6f, 21f)
            quadTo(5.575f, 21f, 5.288f, 20.712f)
            quadTo(5.001f, 20.424f, 5f, 20f)
            quadTo(5f, 19.8f, 5.075f, 19.612f)
            quadTo(5.15f, 19.424f, 5.3f, 19.275f)
            lineTo(11.15f, 13f)
            quadTo(11.5f, 12.65f, 12f, 12.65f)
            quadTo(12.5f, 12.65f, 12.85f, 13f)
            lineTo(18.65f, 18.85f)
            quadTo(18.8f, 19f, 18.875f, 19.188f)
            quadTo(18.95f, 19.376f, 19f, 20f)
            quadTo(19f, 20.425f, 18.712f, 20.713f)
            quadTo(18.424f, 21.001f, 18f, 21f)
            horizontalLineTo(6f)
            close()
            moveTo(3f, 18f)
            verticalLineTo(5f)
            quadTo(3f, 4.175f, 3.588f, 3.588f)
            quadTo(4.176f, 3f, 5f, 3f)
            horizontalLineToRelative(14f)
            quadTo(19.825f, 3f, 20.413f, 3.588f)
            quadTo(21f, 4.176f, 21f, 5f)
            verticalLineTo(18f)
            quadTo(21f, 18.425f, 20.712f, 18.713f)
            quadTo(20.424f, 19f, 20f, 19f)
            quadTo(19.575f, 19f, 19.288f, 18.712f)
            quadTo(19f, 18.424f, 19f, 18f)
            verticalLineTo(5f)
            horizontalLineTo(5f)
            verticalLineTo(18f)
            quadTo(5f, 18.425f, 4.712f, 18.713f)
            quadTo(4.424f, 19f, 4f, 19f)
            quadTo(3.575f, 19f, 3.288f, 18.712f)
            quadTo(3f, 18.424f, 3f, 18f)
            close()
          }
        }
        .build()
    return _AirPlay!!
  }

private var _AirPlay: ImageVector? = null
