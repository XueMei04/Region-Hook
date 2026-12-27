package com.regionhook.app.liquidglass

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object TikTokIcons {

    val Home: ImageVector = ImageVector.Builder(
        name = "Home",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = SolidColor(Color.White),
            pathFillType = PathFillType.EvenOdd
        ) {
            // TikTok rounded pentagon house outer silhouette
            moveTo(10.65f, 3.05f)
            quadTo(12f, 1.95f, 13.35f, 3.05f)
            lineTo(19.65f, 8.20f)
            quadTo(20.75f, 9.10f, 20.75f, 10.50f)
            lineTo(20.75f, 18.20f)
            quadTo(20.75f, 21.00f, 17.95f, 21.00f)
            lineTo(6.05f, 21.00f)
            quadTo(3.25f, 21.00f, 3.25f, 18.20f)
            lineTo(3.25f, 10.50f)
            quadTo(3.25f, 9.10f, 4.35f, 8.20f)
            close()
            // Centered vertical pill cutout
            moveTo(12f, 12.15f)
            curveTo(12.69f, 12.15f, 13.25f, 12.71f, 13.25f, 13.40f)
            lineTo(13.25f, 17.40f)
            curveTo(13.25f, 18.09f, 12.69f, 18.65f, 12f, 18.65f)
            curveTo(11.31f, 18.65f, 10.75f, 18.09f, 10.75f, 17.40f)
            lineTo(10.75f, 13.40f)
            curveTo(10.75f, 12.71f, 11.31f, 12.15f, 12f, 12.15f)
            close()
        }
    }.build()

    val Friends: ImageVector = ImageVector.Builder(
        name = "Friends",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = SolidColor(Color.White),
            pathFillType = PathFillType.NonZero
        ) {
            // Primary person (left) - head
            moveTo(9.4f, 4.2f)
            curveTo(11.33f, 4.2f, 12.9f, 5.77f, 12.9f, 7.7f)
            curveTo(12.9f, 9.63f, 11.33f, 11.2f, 9.4f, 11.2f)
            curveTo(7.47f, 11.2f, 5.9f, 9.63f, 5.9f, 7.7f)
            curveTo(5.9f, 5.77f, 7.47f, 4.2f, 9.4f, 4.2f)
            close()
            // Primary person (left) - shoulders
            moveTo(9.4f, 12.6f)
            curveTo(13.05f, 12.6f, 16.0f, 15.10f, 16.0f, 18.2f)
            curveTo(16.0f, 19.08f, 15.28f, 19.8f, 14.4f, 19.8f)
            lineTo(4.4f, 19.8f)
            curveTo(3.52f, 19.8f, 2.8f, 19.08f, 2.8f, 18.2f)
            curveTo(2.8f, 15.10f, 5.75f, 12.6f, 9.4f, 12.6f)
            close()
            // Secondary person (right, behind) - head
            moveTo(17.1f, 6.2f)
            curveTo(18.59f, 6.2f, 19.8f, 7.41f, 19.8f, 8.9f)
            curveTo(19.8f, 10.39f, 18.59f, 11.6f, 17.1f, 11.6f)
            curveTo(15.61f, 11.6f, 14.4f, 10.39f, 14.4f, 8.9f)
            curveTo(14.4f, 7.41f, 15.61f, 6.2f, 17.1f, 6.2f)
            close()
            // Secondary person (right, behind) - shoulder
            moveTo(17.1f, 12.8f)
            curveTo(19.65f, 12.8f, 21.7f, 14.65f, 21.7f, 17.0f)
            curveTo(21.7f, 17.77f, 21.07f, 18.4f, 20.3f, 18.4f)
            lineTo(17.4f, 18.4f)
            curveTo(17.4f, 16.25f, 16.35f, 14.32f, 14.72f, 13.18f)
            curveTo(15.44f, 12.93f, 16.25f, 12.8f, 17.1f, 12.8f)
            close()
        }
    }.build()

    val Add: ImageVector = ImageVector.Builder(
        name = "Add",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = SolidColor(Color.White),
            pathFillType = PathFillType.NonZero
        ) {
            moveTo(19f, 13f)
            horizontalLineToRelative(-6f)
            verticalLineToRelative(6f)
            horizontalLineToRelative(-2f)
            verticalLineToRelative(-6f)
            horizontalLineTo(5f)
            verticalLineToRelative(-2f)
            horizontalLineToRelative(6f)
            verticalLineTo(5f)
            horizontalLineToRelative(2f)
            verticalLineToRelative(6f)
            horizontalLineToRelative(6f)
            verticalLineToRelative(2f)
            close()
        }
    }.build()

    val Inbox: ImageVector = ImageVector.Builder(
        name = "Inbox",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = SolidColor(Color.White),
            pathFillType = PathFillType.EvenOdd
        ) {
            // TikTok rounded square speech bubble with bottom-left tail
            moveTo(6.4f, 3.5f)
            lineTo(17.6f, 3.5f)
            curveTo(19.53f, 3.5f, 21.1f, 5.07f, 21.1f, 7.0f)
            lineTo(21.1f, 14.2f)
            curveTo(21.1f, 16.13f, 19.53f, 17.7f, 17.6f, 17.7f)
            lineTo(10.0f, 17.7f)
            lineTo(6.55f, 20.65f)
            curveTo(5.88f, 21.22f, 4.85f, 20.75f, 4.85f, 19.87f)
            lineTo(4.85f, 17.42f)
            curveTo(3.67f, 16.86f, 2.9f, 15.63f, 2.9f, 14.2f)
            lineTo(2.9f, 7.0f)
            curveTo(2.9f, 5.07f, 4.47f, 3.5f, 6.4f, 3.5f)
            close()
            // Centered horizontal dash cutout
            moveTo(9.1f, 9.45f)
            lineTo(14.9f, 9.45f)
            curveTo(15.56f, 9.45f, 16.1f, 9.99f, 16.1f, 10.65f)
            curveTo(16.1f, 11.31f, 15.56f, 11.85f, 14.9f, 11.85f)
            lineTo(9.1f, 11.85f)
            curveTo(8.44f, 11.85f, 7.9f, 11.31f, 7.9f, 10.65f)
            curveTo(7.9f, 9.99f, 8.44f, 9.45f, 9.1f, 9.45f)
            close()
        }
    }.build()

    val Profile: ImageVector = ImageVector.Builder(
        name = "Profile",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = SolidColor(Color.White),
            pathFillType = PathFillType.NonZero
        ) {
            // TikTok rounded user head
            moveTo(12f, 3.4f)
            curveTo(14.26f, 3.4f, 16.1f, 5.24f, 16.1f, 7.5f)
            curveTo(16.1f, 9.76f, 14.26f, 11.6f, 12f, 11.6f)
            curveTo(9.74f, 11.6f, 7.9f, 9.76f, 7.9f, 7.5f)
            curveTo(7.9f, 5.24f, 9.74f, 3.4f, 12f, 3.4f)
            close()
            // TikTok rounded shoulders dome
            moveTo(12f, 13.3f)
            curveTo(16.15f, 13.3f, 19.5f, 15.85f, 19.5f, 19.0f)
            curveTo(19.5f, 19.94f, 18.74f, 20.7f, 17.8f, 20.7f)
            lineTo(6.2f, 20.7f)
            curveTo(5.26f, 20.7f, 4.5f, 19.94f, 4.5f, 19.0f)
            curveTo(4.5f, 15.85f, 7.85f, 13.3f, 12f, 13.3f)
            close()
        }
    }.build()

    val Search: ImageVector = ImageVector.Builder(
        name = "Search",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = SolidColor(Color.White),
            pathFillType = PathFillType.NonZero
        ) {
            moveTo(15.5f, 14f)
            horizontalLineToRelative(-0.79f)
            lineToRelative(-0.28f, -0.27f)
            curveTo(15.41f, 12.59f, 16f, 11.11f, 16f, 9.5f)
            curveTo(16f, 5.91f, 13.09f, 3f, 9.5f, 3f)
            reflectiveCurveTo(3f, 5.91f, 3f, 9.5f)
            reflectiveCurveTo(5.91f, 16f, 9.5f, 16f)
            curveToRelative(1.61f, 0f, 3.09f, -0.59f, 4.23f, -1.57f)
            lineToRelative(0.27f, 0.28f)
            verticalLineToRelative(0.79f)
            lineToRelative(5f, 4.99f)
            lineTo(20.49f, 19f)
            lineToRelative(-4.99f, -5f)
            close()
            moveTo(9.5f, 14f)
            curveTo(7.01f, 14f, 5f, 11.99f, 5f, 9.5f)
            reflectiveCurveTo(7.01f, 5f, 9.5f, 5f)
            reflectiveCurveTo(14f, 7.01f, 14f, 9.5f)
            reflectiveCurveTo(11.99f, 14f, 9.5f, 14f)
            close()
        }
    }.build()
}
