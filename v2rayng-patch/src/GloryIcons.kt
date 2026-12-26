package com.v2ray.ang.glory

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Self-contained Material-style vector icons so Glory VPN Compose screens never depend on
 * material-icons-extended (which is not bundled in 2dust/v2rayNG).
 */
object GloryIcons {

    private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector {
        return ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply(block).build()
    }

    private val strokeFill = SolidColor(Color.Black)

    val Menu: ImageVector by lazy {
        icon("Menu") {
            path(stroke = strokeFill, strokeLineWidth = 2.2f, strokeLineCap = StrokeCap.Round) {
                moveTo(4f, 7f); lineTo(20f, 7f)
                moveTo(4f, 12f); lineTo(20f, 12f)
                moveTo(4f, 17f); lineTo(20f, 17f)
            }
        }
    }

    val Back: ImageVector by lazy {
        icon("Back") {
            path(stroke = strokeFill, strokeLineWidth = 2.2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(15f, 18f); lineTo(9f, 12f); lineTo(15f, 6f)
            }
        }
    }

    val Power: ImageVector by lazy {
        icon("Power") {
            path(stroke = strokeFill, strokeLineWidth = 2.4f, strokeLineCap = StrokeCap.Round) {
                moveTo(12f, 3f); lineTo(12f, 11f)
            }
            path(stroke = strokeFill, strokeLineWidth = 2.4f, strokeLineCap = StrokeCap.Round) {
                moveTo(6.34f, 6.64f)
                arcTo(8f, 8f, 0f, isMoreThanHalf = true, isPositiveArc = false, 17.66f, 6.64f)
            }
        }
    }

    val Sparkle: ImageVector by lazy {
        icon("Sparkle") {
            path(fill = strokeFill, pathFillType = PathFillType.NonZero) {
                moveTo(12f, 2f); lineTo(14.6f, 9.4f); lineTo(22f, 12f); lineTo(14.6f, 14.6f)
                lineTo(12f, 22f); lineTo(9.4f, 14.6f); lineTo(2f, 12f); lineTo(9.4f, 9.4f); close()
            }
        }
    }

    val Bolt: ImageVector by lazy {
        icon("Bolt") {
            path(fill = strokeFill) {
                moveTo(13f, 2f); lineTo(4f, 14f); lineTo(11f, 14f); lineTo(10f, 22f)
                lineTo(20f, 10f); lineTo(13f, 10f); close()
            }
        }
    }

    val Refresh: ImageVector by lazy {
        icon("Refresh") {
            path(stroke = strokeFill, strokeLineWidth = 2.1f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(20f, 12f)
                arcTo(8f, 8f, 0f, isMoreThanHalf = true, isPositiveArc = true, 17.6f, 6.3f)
                moveTo(20f, 4f); lineTo(20f, 9f); lineTo(15f, 9f)
            }
        }
    }

    val Speed: ImageVector by lazy {
        icon("Speed") {
            path(stroke = strokeFill, strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(4f, 16f)
                arcTo(8f, 8f, 0f, isMoreThanHalf = true, isPositiveArc = true, 20f, 16f)
                moveTo(12f, 16f); lineTo(16.5f, 10.5f)
            }
        }
    }

    val Terminal: ImageVector by lazy {
        icon("Terminal") {
            path(stroke = strokeFill, strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(4f, 5f); lineTo(20f, 5f); lineTo(20f, 19f); lineTo(4f, 19f); close()
                moveTo(8f, 10f); lineTo(11f, 12.5f); lineTo(8f, 15f)
                moveTo(13f, 15f); lineTo(16.5f, 15f)
            }
        }
    }

    val SplitTunnel: ImageVector by lazy {
        icon("SplitTunnel") {
            path(stroke = strokeFill, strokeLineWidth = 2.1f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(12f, 20f); lineTo(12f, 12f)
                moveTo(12f, 12f); lineTo(6f, 6f)
                moveTo(12f, 12f); lineTo(18f, 6f)
                moveTo(6f, 10f); lineTo(6f, 6f); lineTo(10f, 6f)
                moveTo(14f, 6f); lineTo(18f, 6f); lineTo(18f, 10f)
            }
        }
    }

    val Moon: ImageVector by lazy {
        icon("Moon") {
            path(stroke = strokeFill, strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(20f, 14.5f)
                arcTo(8f, 8f, 0f, isMoreThanHalf = true, isPositiveArc = true, 9.5f, 4f)
                arcTo(6.5f, 6.5f, 0f, isMoreThanHalf = false, isPositiveArc = false, 20f, 14.5f)
                close()
            }
        }
    }

    val Sun: ImageVector by lazy {
        icon("Sun") {
            path(stroke = strokeFill, strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round) {
                moveTo(12f, 8f)
                arcTo(4f, 4f, 0f, isMoreThanHalf = true, isPositiveArc = true, 11.99f, 8f)
                moveTo(12f, 2f); lineTo(12f, 4.5f)
                moveTo(12f, 19.5f); lineTo(12f, 22f)
                moveTo(2f, 12f); lineTo(4.5f, 12f)
                moveTo(19.5f, 12f); lineTo(22f, 12f)
                moveTo(4.9f, 4.9f); lineTo(6.7f, 6.7f)
                moveTo(17.3f, 17.3f); lineTo(19.1f, 19.1f)
                moveTo(19.1f, 4.9f); lineTo(17.3f, 6.7f)
                moveTo(6.7f, 17.3f); lineTo(4.9f, 19.1f)
            }
        }
    }

    val Globe: ImageVector by lazy {
        icon("Globe") {
            path(stroke = strokeFill, strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round) {
                moveTo(12f, 3f)
                arcTo(9f, 9f, 0f, isMoreThanHalf = true, isPositiveArc = true, 11.99f, 3f)
                moveTo(3.5f, 12f); lineTo(20.5f, 12f)
                moveTo(12f, 3f); quadTo(16f, 12f, 12f, 21f)
                moveTo(12f, 3f); quadTo(8f, 12f, 12f, 21f)
            }
        }
    }

    val Logout: ImageVector by lazy {
        icon("Logout") {
            path(stroke = strokeFill, strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(10f, 4f); lineTo(5f, 4f); lineTo(5f, 20f); lineTo(10f, 20f)
                moveTo(15f, 8f); lineTo(20f, 12f); lineTo(15f, 16f)
                moveTo(20f, 12f); lineTo(10f, 12f)
            }
        }
    }

    val Settings: ImageVector by lazy {
        icon("Settings") {
            path(stroke = strokeFill, strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round) {
                moveTo(12f, 8.5f)
                arcTo(3.5f, 3.5f, 0f, isMoreThanHalf = true, isPositiveArc = true, 11.99f, 8.5f)
                moveTo(12f, 3f); lineTo(12f, 5f)
                moveTo(12f, 19f); lineTo(12f, 21f)
                moveTo(3f, 12f); lineTo(5f, 12f)
                moveTo(19f, 12f); lineTo(21f, 12f)
                moveTo(5.6f, 5.6f); lineTo(7.1f, 7.1f)
                moveTo(16.9f, 16.9f); lineTo(18.4f, 18.4f)
                moveTo(18.4f, 5.6f); lineTo(16.9f, 7.1f)
                moveTo(7.1f, 16.9f); lineTo(5.6f, 18.4f)
            }
        }
    }

    val Copy: ImageVector by lazy {
        icon("Copy") {
            path(stroke = strokeFill, strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(9f, 9f); lineTo(19f, 9f); lineTo(19f, 20f); lineTo(9f, 20f); close()
                moveTo(15f, 9f); lineTo(15f, 5f); lineTo(5f, 5f); lineTo(5f, 16f); lineTo(9f, 16f)
            }
        }
    }

    val Delete: ImageVector by lazy {
        icon("Delete") {
            path(stroke = strokeFill, strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(4f, 7f); lineTo(20f, 7f)
                moveTo(9f, 7f); lineTo(9f, 4f); lineTo(15f, 4f); lineTo(15f, 7f)
                moveTo(7f, 7f); lineTo(8f, 20f); lineTo(16f, 20f); lineTo(17f, 7f)
            }
        }
    }

    val Search: ImageVector by lazy {
        icon("Search") {
            path(stroke = strokeFill, strokeLineWidth = 2.1f, strokeLineCap = StrokeCap.Round) {
                moveTo(11f, 4f)
                arcTo(7f, 7f, 0f, isMoreThanHalf = true, isPositiveArc = true, 10.99f, 4f)
                moveTo(16.5f, 16.5f); lineTo(21f, 21f)
            }
        }
    }

    val CheckCircle: ImageVector by lazy {
        icon("CheckCircle") {
            path(stroke = strokeFill, strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(12f, 3f)
                arcTo(9f, 9f, 0f, isMoreThanHalf = true, isPositiveArc = true, 11.99f, 3f)
                moveTo(8f, 12.5f); lineTo(11f, 15.5f); lineTo(16.5f, 9.5f)
            }
        }
    }

    val Close: ImageVector by lazy {
        icon("Close") {
            path(stroke = strokeFill, strokeLineWidth = 2.2f, strokeLineCap = StrokeCap.Round) {
                moveTo(6f, 6f); lineTo(18f, 18f)
                moveTo(18f, 6f); lineTo(6f, 18f)
            }
        }
    }

    val Person: ImageVector by lazy {
        icon("Person") {
            path(stroke = strokeFill, strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round) {
                moveTo(12f, 4f)
                arcTo(4f, 4f, 0f, isMoreThanHalf = true, isPositiveArc = true, 11.99f, 4f)
                moveTo(4f, 20f); quadTo(12f, 13f, 20f, 20f)
            }
        }
    }

    val Server: ImageVector by lazy {
        icon("Server") {
            path(stroke = strokeFill, strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(4f, 5f); lineTo(20f, 5f); lineTo(20f, 10f); lineTo(4f, 10f); close()
                moveTo(4f, 14f); lineTo(20f, 14f); lineTo(20f, 19f); lineTo(4f, 19f); close()
                moveTo(7.5f, 7.5f); lineTo(8.5f, 7.5f)
                moveTo(7.5f, 16.5f); lineTo(8.5f, 16.5f)
            }
        }
    }

    val Link: ImageVector by lazy {
        icon("Link") {
            path(stroke = strokeFill, strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round) {
                moveTo(10f, 13f); lineTo(14f, 11f)
                moveTo(9f, 16f); lineTo(6.5f, 16f)
                arcTo(4f, 4f, 0f, isMoreThanHalf = true, isPositiveArc = true, 6.5f, 8f); lineTo(9f, 8f)
                moveTo(15f, 8f); lineTo(17.5f, 8f)
                arcTo(4f, 4f, 0f, isMoreThanHalf = true, isPositiveArc = true, 17.5f, 16f); lineTo(15f, 16f)
            }
        }
    }

    val Shield: ImageVector by lazy {
        icon("Shield") {
            path(stroke = strokeFill, strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(12f, 3f); lineTo(19f, 6f); lineTo(19f, 12f)
                quadTo(19f, 18f, 12f, 21f)
                quadTo(5f, 18f, 5f, 12f); lineTo(5f, 6f); close()
            }
        }
    }

    val QrCode: ImageVector by lazy {
        icon("QrCode") {
            path(stroke = strokeFill, strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(4f, 4f); lineTo(10f, 4f); lineTo(10f, 10f); lineTo(4f, 10f); close()
                moveTo(14f, 4f); lineTo(20f, 4f); lineTo(20f, 10f); lineTo(14f, 10f); close()
                moveTo(4f, 14f); lineTo(10f, 14f); lineTo(10f, 20f); lineTo(4f, 20f); close()
                moveTo(14f, 14f); lineTo(16f, 14f); moveTo(19f, 14f); lineTo(20f, 14f)
                moveTo(14f, 17f); lineTo(17f, 17f); lineTo(17f, 20f)
                moveTo(20f, 17f); lineTo(20f, 20f); lineTo(19f, 20f)
            }
        }
    }

    val PinFilled: ImageVector by lazy {
        icon("PinFilled") {
            path(fill = strokeFill) {
                moveTo(16f, 3f); lineTo(16f, 5f); lineTo(15f, 5f); lineTo(15f, 10.5f)
                lineTo(17.5f, 13f); lineTo(17.5f, 15f); lineTo(13f, 15f); lineTo(13f, 21f)
                lineTo(12f, 22f); lineTo(11f, 21f); lineTo(11f, 15f); lineTo(6.5f, 15f)
                lineTo(6.5f, 13f); lineTo(9f, 10.5f); lineTo(9f, 5f); lineTo(8f, 5f)
                lineTo(8f, 3f); close()
            }
        }
    }

    val PinOutline: ImageVector by lazy {
        icon("PinOutline") {
            path(stroke = strokeFill, strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(9f, 4f); lineTo(15f, 4f)
                moveTo(10f, 4f); lineTo(10f, 10.5f); lineTo(7.5f, 13.5f); lineTo(16.5f, 13.5f); lineTo(14f, 10.5f); lineTo(14f, 4f)
                moveTo(12f, 13.5f); lineTo(12f, 20.5f)
            }
        }
    }

    val Calendar: ImageVector by lazy {
        icon("Calendar") {
            path(stroke = strokeFill, strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(4f, 6f); lineTo(20f, 6f); lineTo(20f, 20f); lineTo(4f, 20f); close()
                moveTo(8f, 3f); lineTo(8f, 6f)
                moveTo(16f, 3f); lineTo(16f, 6f)
                moveTo(4f, 10f); lineTo(20f, 10f)
            }
        }
    }

    val DataUsage: ImageVector by lazy {
        icon("DataUsage") {
            path(stroke = strokeFill, strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round) {
                moveTo(12f, 3f)
                arcTo(9f, 9f, 0f, isMoreThanHalf = true, isPositiveArc = true, 4.5f, 17f)
                moveTo(12f, 12f); lineTo(12f, 7f)
                moveTo(12f, 12f); lineTo(16f, 14f)
            }
        }
    }

    val Gallery: ImageVector by lazy {
        icon("Gallery") {
            path(stroke = strokeFill, strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(4f, 5f); lineTo(20f, 5f); lineTo(20f, 19f); lineTo(4f, 19f); close()
                moveTo(4f, 16f); lineTo(9f, 11f); lineTo(13f, 15f); lineTo(16f, 12f); lineTo(20f, 16f)
                moveTo(9f, 9f); lineTo(9.1f, 9f)
            }
        }
    }

    val Download: ImageVector by lazy {
        icon("Download") {
            path(stroke = strokeFill, strokeLineWidth = 2.1f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(12f, 3f); lineTo(12f, 15f)
                moveTo(7.5f, 10.5f); lineTo(12f, 15f); lineTo(16.5f, 10.5f)
                moveTo(4f, 19f); lineTo(20f, 19f)
            }
        }
    }

    val Bell: ImageVector by lazy {
        icon("Bell") {
            path(stroke = strokeFill, strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(6f, 16f); lineTo(18f, 16f)
                moveTo(7f, 16f); lineTo(7f, 10f)
                arcTo(5f, 5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 17f, 10f)
                lineTo(17f, 16f)
                moveTo(10f, 19f); quadTo(12f, 21f, 14f, 19f)
            }
        }
    }

    val Devices: ImageVector by lazy {
        icon("Devices") {
            path(stroke = strokeFill, strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(3f, 6f); lineTo(16f, 6f); lineTo(16f, 15f); lineTo(3f, 15f); close()
                moveTo(2f, 18f); lineTo(12f, 18f)
                moveTo(15f, 10f); lineTo(21f, 10f); lineTo(21f, 19f); lineTo(15f, 19f); close()
            }
        }
    }

    val Support: ImageVector by lazy {
        icon("Support") {
            path(stroke = strokeFill, strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(4f, 12f)
                arcTo(8f, 8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 20f, 12f)
                moveTo(4f, 12f); lineTo(4f, 16f); lineTo(7f, 16f); lineTo(7f, 12f); close()
                moveTo(17f, 12f); lineTo(20f, 12f); lineTo(20f, 16f); lineTo(17f, 16f); close()
                moveTo(20f, 16f); quadTo(20f, 20f, 14f, 20f); lineTo(12f, 20f)
            }
        }
    }

    val Renew: ImageVector by lazy {
        icon("Renew") {
            path(stroke = strokeFill, strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(5f, 12f)
                arcTo(7f, 7f, 0f, isMoreThanHalf = false, isPositiveArc = true, 17.5f, 7.5f)
                moveTo(17.5f, 4f); lineTo(17.5f, 7.5f); lineTo(14f, 7.5f)
                moveTo(19f, 12f)
                arcTo(7f, 7f, 0f, isMoreThanHalf = false, isPositiveArc = true, 6.5f, 16.5f)
                moveTo(6.5f, 20f); lineTo(6.5f, 16.5f); lineTo(10f, 16.5f)
            }
        }
    }

    val ChevronRight: ImageVector by lazy {
        icon("ChevronRight") {
            path(stroke = strokeFill, strokeLineWidth = 2.2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(9f, 6f); lineTo(15f, 12f); lineTo(9f, 18f)
            }
        }
    }

    val AdBlock: ImageVector by lazy {
        icon("AdBlock") {
            path(stroke = strokeFill, strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(12f, 3f); lineTo(19f, 6f); lineTo(19f, 12f)
                quadTo(19f, 18f, 12f, 21f)
                quadTo(5f, 18f, 5f, 12f); lineTo(5f, 6f); close()
                moveTo(8.5f, 8.5f); lineTo(15.5f, 15.5f)
            }
        }
    }
}



