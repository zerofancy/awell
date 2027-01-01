package top.ntutn.awall.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import top.ntutn.awall.photos.BackgroundStyle

private data class RectSpec(val x: Float, val y: Float, val w: Float, val h: Float, val color: Color)

private data class TriangleSpec(
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
    val x3: Float,
    val y3: Float,
    val color: Color,
)

private val RANDOM_RECT_SPECS = listOf(
    RectSpec(0f, 0f, 0.56f, 0.28f, Color(0xFFE07A5F)),
    RectSpec(0.52f, 0f, 0.48f, 0.34f, Color(0xFF3D405B)),
    RectSpec(0f, 0.25f, 0.46f, 0.32f, Color(0xFF81B29A)),
    RectSpec(0.42f, 0.30f, 0.58f, 0.28f, Color(0xFFF2CC8F)),
    RectSpec(0f, 0.56f, 0.62f, 0.24f, Color(0xFF5C6B9C)),
    RectSpec(0.55f, 0.55f, 0.45f, 0.26f, Color(0xFFD16D82)),
    RectSpec(0f, 0.78f, 0.48f, 0.22f, Color(0xFF6D9DC5)),
    RectSpec(0.45f, 0.76f, 0.55f, 0.24f, Color(0xFFE09F6D)),
)

private val LOW_POLY_SPECS = listOf(
    TriangleSpec(0f, 0f, 0.62f, 0f, 0.36f, 0.24f, Color(0xFF2C4A6B)),
    TriangleSpec(0.62f, 0f, 1f, 0f, 0.80f, 0.22f, Color(0xFF3E6387)),
    TriangleSpec(0.62f, 0f, 0.80f, 0.22f, 0.36f, 0.24f, Color(0xFF4F7799)),
    TriangleSpec(0f, 0f, 0.36f, 0.24f, 0f, 0.36f, Color(0xFF223954)),
    TriangleSpec(1f, 0f, 1f, 0.34f, 0.80f, 0.22f, Color(0xFF2F4D6D)),
    TriangleSpec(0f, 0.36f, 0.36f, 0.24f, 0.48f, 0.52f, Color(0xFF5E6D8A)),
    TriangleSpec(0.36f, 0.24f, 0.80f, 0.22f, 0.48f, 0.52f, Color(0xFF7D6B7F)),
    TriangleSpec(0.80f, 0.22f, 1f, 0.34f, 0.86f, 0.56f, Color(0xFF475672)),
    TriangleSpec(0.80f, 0.22f, 0.86f, 0.56f, 0.48f, 0.52f, Color(0xFF645A73)),
    TriangleSpec(0f, 0.36f, 0.48f, 0.52f, 0f, 0.72f, Color(0xFF2A3A54)),
    TriangleSpec(0f, 0.72f, 0.48f, 0.52f, 0.54f, 0.78f, Color(0xFF414B68)),
    TriangleSpec(0.48f, 0.52f, 0.86f, 0.56f, 0.54f, 0.78f, Color(0xFF58506B)),
    TriangleSpec(0.86f, 0.56f, 1f, 0.34f, 1f, 0.74f, Color(0xFF2F3952)),
    TriangleSpec(0.86f, 0.56f, 1f, 0.74f, 0.54f, 0.78f, Color(0xFF43445E)),
    TriangleSpec(0f, 0.72f, 0.54f, 0.78f, 0f, 1f, Color(0xFF222C40)),
    TriangleSpec(0f, 1f, 0.54f, 0.78f, 0.62f, 1f, Color(0xFF343C54)),
    TriangleSpec(0.54f, 0.78f, 1f, 0.74f, 0.62f, 1f, Color(0xFF47435C)),
    TriangleSpec(1f, 0.74f, 1f, 1f, 0.62f, 1f, Color(0xFF292D42)),
)

private val TEXTURE_GRAINS = List(160) { i ->
    val x = ((i * 73 + 17) % 100) / 100f
    val y = ((i * 41 + 29) % 100) / 100f
    Triple(x, y, i % 2 == 0)
}

@Composable
internal fun WallpaperStyleCanvas(
    style: String,
    nightDimming: Boolean,
    showPhoto: Boolean,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        when (BackgroundStyle.normalize(style)) {
            BackgroundStyle.RANDOM_RECTANGLES -> drawRandomRectangles()
            BackgroundStyle.BLURRED_PHOTO -> drawBlurredPhoto()
            BackgroundStyle.DARK_TEXTURE -> drawDarkTexture()
            BackgroundStyle.LOW_POLY -> drawLowPoly()
        }
        if (showPhoto) {
            drawCenteredSamplePhoto()
        }
        if (nightDimming) {
            drawRect(Color(0x84060912))
        }
    }
}

@Composable
internal fun SelectionCheckBadge(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.14f
        val path = Path().apply {
            moveTo(size.width * 0.25f, size.height * 0.52f)
            lineTo(size.width * 0.43f, size.height * 0.70f)
            lineTo(size.width * 0.76f, size.height * 0.34f)
        }
        drawPath(
            path = path,
            color = tint,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

private fun DrawScope.drawRandomRectangles() {
    drawRect(Color(0xFF252936))
    val w = size.width
    val h = size.height
    for (spec in RANDOM_RECT_SPECS) {
        drawRect(
            color = spec.color,
            topLeft = Offset(spec.x * w, spec.y * h),
            size = Size(spec.w * w, spec.h * h),
        )
    }
}

private fun DrawScope.drawBlurredPhoto() {
    val w = size.width
    val h = size.height
    drawRect(
        brush = Brush.linearGradient(
            colors = listOf(
                Color(0xFF324D70),
                Color(0xFF6B4D5F),
                Color(0xFF4C425C),
                Color(0xFF1E2838),
            ),
            start = Offset.Zero,
            end = Offset(w, h),
        ),
    )
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(Color(0x6BF4B27A), Color.Transparent),
            center = Offset(w * 0.30f, h * 0.18f),
            radius = w * 0.72f,
        ),
    )
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(Color(0x5976B3D6), Color.Transparent),
            center = Offset(w * 0.75f, h * 0.82f),
            radius = w * 0.72f,
        ),
    )
    drawRect(Color(0x3D000000))
}

private fun DrawScope.drawDarkTexture() {
    val w = size.width
    val h = size.height
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(Color(0xFF1E2B3D), Color(0xFF151A24), Color(0xFF2A1F26)),
        ),
    )
    val dotSize = Size(1.5f, 1.5f)
    for ((nx, ny, light) in TEXTURE_GRAINS) {
        drawRect(
            color = if (light) Color(0x18FFFFFF) else Color(0x2E000000),
            topLeft = Offset(nx * w, ny * h),
            size = dotSize,
        )
    }
}

private fun DrawScope.drawLowPoly() {
    val w = size.width
    val h = size.height
    for (tri in LOW_POLY_SPECS) {
        val path = Path().apply {
            moveTo(tri.x1 * w, tri.y1 * h)
            lineTo(tri.x2 * w, tri.y2 * h)
            lineTo(tri.x3 * w, tri.y3 * h)
            close()
        }
        drawPath(path = path, color = tri.color)
    }
}

private fun DrawScope.drawCenteredSamplePhoto() {
    val w = size.width
    val h = size.height
    val pw = w * 0.90f
    val ph = pw * 0.66f
    val px = (w - pw) / 2f
    val py = (h - ph) / 2f

    // Subtle elevation frame behind the centered intact photo.
    drawRect(
        color = Color(0x4D000000),
        topLeft = Offset(px - 1f, py + 2f),
        size = Size(pw + 2f, ph + 2f),
    )

    // Sunset sky.
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(Color(0xFF4F6D9A), Color(0xFFD98A6C), Color(0xFFF2C58E)),
            startY = py,
            endY = py + ph,
        ),
        topLeft = Offset(px, py),
        size = Size(pw, ph),
    )

    // Sun.
    drawCircle(
        color = Color(0xEBFFF3D6),
        radius = pw * 0.095f,
        center = Offset(px + pw * 0.70f, py + ph * 0.38f),
    )

    // Distant mountain silhouette.
    val backRidge = Path().apply {
        moveTo(px, py + ph)
        lineTo(px + pw * 0.28f, py + ph * 0.56f)
        lineTo(px + pw * 0.56f, py + ph * 0.76f)
        lineTo(px + pw * 0.82f, py + ph * 0.48f)
        lineTo(px + pw, py + ph * 0.72f)
        lineTo(px + pw, py + ph)
        close()
    }
    drawPath(backRidge, Color(0xFF2B3347))

    // Foreground ridge.
    val frontRidge = Path().apply {
        moveTo(px, py + ph)
        lineTo(px + pw * 0.35f, py + ph * 0.72f)
        lineTo(px + pw * 0.72f, py + ph * 0.86f)
        lineTo(px + pw, py + ph * 0.78f)
        lineTo(px + pw, py + ph)
        close()
    }
    drawPath(frontRidge, Color(0xFF191F2E))
}
