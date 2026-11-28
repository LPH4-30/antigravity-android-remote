package com.antigravity.remote.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import com.antigravity.remote.ui.theme.LocalPlayfulPalette
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private fun DrawScope.drawFourPointStar(
    center: Offset,
    radius: Float,
    fill: Color,
    strokeColor: Color,
    strokeWidth: Float,
    scale: Float = 1f
) {
    val r = radius * scale
    val inner = r * 0.34f
    val path = Path().apply {
        moveTo(center.x, center.y - r)
        quadraticTo(center.x + inner * 0.4f, center.y - inner * 0.4f, center.x + r, center.y)
        quadraticTo(center.x + inner * 0.4f, center.y + inner * 0.4f, center.x, center.y + r)
        quadraticTo(center.x - inner * 0.4f, center.y + inner * 0.4f, center.x - r, center.y)
        quadraticTo(center.x - inner * 0.4f, center.y - inner * 0.4f, center.x, center.y - r)
        close()
    }
    drawPath(path, color = fill)
    drawPath(
        path,
        color = strokeColor,
        style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
    )
}

private fun DrawScope.drawFluffyCloud(
    center: Offset,
    width: Float,
    height: Float,
    fill: Color,
    strokeColor: Color,
    strokeWidth: Float
) {
    val left = center.x - width * 0.5f
    val right = center.x + width * 0.5f
    val bottom = center.y + height * 0.35f

    val path = Path().apply {
        moveTo(left + width * 0.16f, bottom)
        // Left bump
        cubicTo(
            left - width * 0.04f, bottom,
            left - width * 0.04f, center.y - height * 0.08f,
            left + width * 0.22f, center.y - height * 0.06f
        )
        // Center tall puff
        cubicTo(
            left + width * 0.24f, center.y - height * 0.58f,
            right - width * 0.26f, center.y - height * 0.58f,
            right - width * 0.22f, center.y - height * 0.08f
        )
        // Right bump
        cubicTo(
            right + width * 0.05f, center.y - height * 0.1f,
            right + width * 0.04f, bottom,
            right - width * 0.15f, bottom
        )
        close()
    }
    drawPath(path, color = fill)
    drawPath(
        path,
        color = strokeColor,
        style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
    )
}

/**
 * Pairing screen hero illustration: friendly desktop monitor and smartphone floating gently
 * opposite each other, connected by a glowing star-arc and gliding paper plane.
 */
@Composable
fun PairingCompanionIllustration(
    modifier: Modifier = Modifier.size(width = 276.dp, height = 166.dp)
) {
    val palette = LocalPlayfulPalette.current
    val transition = rememberInfiniteTransition(label = "pairingIllust")

    val floatA by transition.animateFloat(
        initialValue = -5f,
        targetValue = 5f,
        animationSpec = infiniteRepeatable(
            animation = tween(2400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "floatA"
    )
    val floatB by transition.animateFloat(
        initialValue = 5f,
        targetValue = -5f,
        animationSpec = infiniteRepeatable(
            animation = tween(2600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "floatB"
    )
    val twinkle by transition.animateFloat(
        initialValue = 0.72f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(
            animation = tween(1450, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "twinkle"
    )
    val planeProgress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(2800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "planeProgress"
    )

    val ink = if (palette.isDark) Color(0xFFEBE4D8) else Color(0xFF1E1E1E)
    val paper = if (palette.isDark) Color(0xFF2E2A26) else Color(0xFFFFFFFF)
    val softHalo = if (palette.isDark) Color(0xFF2A2622) else Color(0xFFFFF4DC)

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = 2.2.dp.toPx()
        val thinStroke = 1.6.dp.toPx()
        val floatAPx = floatA.dp.toPx() * 0.75f
        val floatBPx = floatB.dp.toPx() * 0.75f

        // Soft backdrop circle & cloud
        drawCircle(
            color = softHalo,
            radius = h * 0.44f,
            center = Offset(w * 0.50f, h * 0.54f)
        )
        drawFluffyCloud(
            center = Offset(w * 0.22f, h * 0.24f + floatBPx * 0.4f),
            width = w * 0.24f,
            height = h * 0.19f,
            fill = paper,
            strokeColor = ink,
            strokeWidth = thinStroke
        )
        drawFluffyCloud(
            center = Offset(w * 0.80f, h * 0.22f + floatAPx * 0.4f),
            width = w * 0.21f,
            height = h * 0.17f,
            fill = paper,
            strokeColor = ink,
            strokeWidth = thinStroke
        )

        // Dashed connection arc between Desktop & Phone
        val arcPath = Path().apply {
            moveTo(w * 0.34f, h * 0.46f + floatAPx * 0.5f)
            quadraticTo(w * 0.52f, h * 0.10f, w * 0.71f, h * 0.48f + floatBPx * 0.5f)
        }
        drawPath(
            path = arcPath,
            color = palette.coral,
            style = Stroke(
                width = 2.dp.toPx(),
                cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f), 0f)
            )
        )

        // Gliding paper plane along the quadratic arc
        val t = 0.25f + planeProgress * 0.5f
        val oneMinusT = 1f - t
        val p0 = Offset(w * 0.34f, h * 0.46f + floatAPx * 0.5f)
        val p1 = Offset(w * 0.52f, h * 0.10f)
        val p2 = Offset(w * 0.71f, h * 0.48f + floatBPx * 0.5f)
        val px = oneMinusT * oneMinusT * p0.x + 2 * oneMinusT * t * p1.x + t * t * p2.x
        val py = oneMinusT * oneMinusT * p0.y + 2 * oneMinusT * t * p1.y + t * t * p2.y
        val planeSize = 14.dp.toPx()
        val planePath = Path().apply {
            moveTo(px + planeSize, py - planeSize * 0.15f)
            lineTo(px - planeSize * 0.7f, py - planeSize * 0.55f)
            lineTo(px - planeSize * 0.35f, py + planeSize * 0.08f)
            lineTo(px - planeSize * 0.65f, py + planeSize * 0.62f)
            close()
        }
        drawPath(planePath, color = palette.coral)
        drawPath(
            planePath,
            color = ink,
            style = Stroke(width = thinStroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        // Left: Cute Desktop Monitor
        val monLeft = w * 0.08f
        val monTop = h * 0.36f + floatAPx
        val monW = w * 0.34f
        val monH = h * 0.40f
        // Flat offset shadow
        drawRoundRect(
            color = ink.copy(alpha = if (palette.isDark) 0.45f else 0.9f),
            topLeft = Offset(monLeft + 4.dp.toPx(), monTop + 4.dp.toPx()),
            size = Size(monW, monH),
            cornerRadius = CornerRadius(12.dp.toPx())
        )
        // Monitor body
        drawRoundRect(
            color = paper,
            topLeft = Offset(monLeft, monTop),
            size = Size(monW, monH),
            cornerRadius = CornerRadius(12.dp.toPx())
        )
        drawRoundRect(
            color = ink,
            topLeft = Offset(monLeft, monTop),
            size = Size(monW, monH),
            cornerRadius = CornerRadius(12.dp.toPx()),
            style = Stroke(width = stroke)
        )
        // Screen pastel sky header
        drawRoundRect(
            color = palette.skyTint,
            topLeft = Offset(monLeft + 7.dp.toPx(), monTop + 7.dp.toPx()),
            size = Size(monW - 14.dp.toPx(), monH - 14.dp.toPx()),
            cornerRadius = CornerRadius(7.dp.toPx())
        )
        // Cute happy eyes & smile on desktop screen
        val eyeY = monTop + monH * 0.44f
        drawCircle(ink, radius = 2.4.dp.toPx(), center = Offset(monLeft + monW * 0.36f, eyeY))
        drawCircle(ink, radius = 2.4.dp.toPx(), center = Offset(monLeft + monW * 0.64f, eyeY))
        val smilePath = Path().apply {
            moveTo(monLeft + monW * 0.43f, eyeY + 7.dp.toPx())
            quadraticTo(
                monLeft + monW * 0.50f,
                eyeY + 13.dp.toPx(),
                monLeft + monW * 0.57f,
                eyeY + 7.dp.toPx()
            )
        }
        drawPath(smilePath, color = ink, style = Stroke(width = thinStroke, cap = StrokeCap.Round))
        // Rosy cheeks
        drawCircle(palette.coral.copy(alpha = 0.55f), radius = 3.2.dp.toPx(), center = Offset(monLeft + monW * 0.28f, eyeY + 6.dp.toPx()))
        drawCircle(palette.coral.copy(alpha = 0.55f), radius = 3.2.dp.toPx(), center = Offset(monLeft + monW * 0.72f, eyeY + 6.dp.toPx()))
        // Stand
        val standCx = monLeft + monW * 0.5f
        val standTop = monTop + monH
        drawLine(ink, Offset(standCx, standTop), Offset(standCx, standTop + 11.dp.toPx()), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(ink, Offset(standCx - 16.dp.toPx(), standTop + 11.dp.toPx()), Offset(standCx + 16.dp.toPx(), standTop + 11.dp.toPx()), strokeWidth = stroke, cap = StrokeCap.Round)

        // Right: Cute Smartphone
        val phLeft = w * 0.67f
        val phTop = h * 0.34f + floatBPx
        val phW = w * 0.22f
        val phH = h * 0.50f
        drawRoundRect(
            color = ink.copy(alpha = if (palette.isDark) 0.45f else 0.9f),
            topLeft = Offset(phLeft + 4.dp.toPx(), phTop + 4.dp.toPx()),
            size = Size(phW, phH),
            cornerRadius = CornerRadius(14.dp.toPx())
        )
        drawRoundRect(
            color = palette.butter,
            topLeft = Offset(phLeft, phTop),
            size = Size(phW, phH),
            cornerRadius = CornerRadius(14.dp.toPx())
        )
        drawRoundRect(
            color = ink,
            topLeft = Offset(phLeft, phTop),
            size = Size(phW, phH),
            cornerRadius = CornerRadius(14.dp.toPx()),
            style = Stroke(width = stroke)
        )
        // Inner white phone screen
        drawRoundRect(
            color = paper,
            topLeft = Offset(phLeft + 5.dp.toPx(), phTop + 10.dp.toPx()),
            size = Size(phW - 10.dp.toPx(), phH - 20.dp.toPx()),
            cornerRadius = CornerRadius(8.dp.toPx())
        )
        drawRoundRect(
            color = ink,
            topLeft = Offset(phLeft + 5.dp.toPx(), phTop + 10.dp.toPx()),
            size = Size(phW - 10.dp.toPx(), phH - 20.dp.toPx()),
            cornerRadius = CornerRadius(8.dp.toPx()),
            style = Stroke(width = thinStroke)
        )
        // Tiny playful chat bubbles inside phone
        drawRoundRect(
            color = palette.coral,
            topLeft = Offset(phLeft + 10.dp.toPx(), phTop + 18.dp.toPx()),
            size = Size(phW * 0.46f, 9.dp.toPx()),
            cornerRadius = CornerRadius(4.dp.toPx())
        )
        drawRoundRect(
            color = palette.mint,
            topLeft = Offset(phLeft + phW * 0.34f, phTop + 32.dp.toPx()),
            size = Size(phW * 0.48f, 9.dp.toPx()),
            cornerRadius = CornerRadius(4.dp.toPx())
        )
        drawRoundRect(
            color = palette.sky,
            topLeft = Offset(phLeft + 10.dp.toPx(), phTop + 46.dp.toPx()),
            size = Size(phW * 0.38f, 8.dp.toPx()),
            cornerRadius = CornerRadius(4.dp.toPx())
        )

        // Twinkling 4-point stars
        drawFourPointStar(
            center = Offset(w * 0.50f, h * 0.66f),
            radius = 9.dp.toPx(),
            fill = palette.butter,
            strokeColor = ink,
            strokeWidth = thinStroke,
            scale = twinkle
        )
        drawFourPointStar(
            center = Offset(w * 0.55f, h * 0.25f),
            radius = 6.5.dp.toPx(),
            fill = palette.mint,
            strokeColor = ink,
            strokeWidth = thinStroke,
            scale = 1.9f - twinkle
        )
        drawCircle(
            color = palette.sky,
            radius = 3.5.dp.toPx(),
            center = Offset(w * 0.45f, h * 0.80f + floatAPx * 0.3f)
        )
    }
}

/**
 * Chat empty/welcome illustration directly echoing the user's Evermade playful flat reference:
 * a charming floating character climbing/reaching for a butter-yellow crescent moon among
 * soft ink-outlined clouds and twinkling stars — capturing "Antigravity".
 */
@Composable
fun AntigravityMoonIllustration(
    modifier: Modifier = Modifier.size(width = 250.dp, height = 190.dp)
) {
    val palette = LocalPlayfulPalette.current
    val transition = rememberInfiniteTransition(label = "moonIllust")

    val charFloat by transition.animateFloat(
        initialValue = -6f,
        targetValue = 6f,
        animationSpec = infiniteRepeatable(
            animation = tween(2500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "charFloat"
    )
    val moonBob by transition.animateFloat(
        initialValue = 3f,
        targetValue = -4f,
        animationSpec = infiniteRepeatable(
            animation = tween(3100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "moonBob"
    )
    val starPulse by transition.animateFloat(
        initialValue = 0.7f,
        targetValue = 1.2f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "starPulse"
    )

    val ink = if (palette.isDark) Color(0xFFEBE4D8) else Color(0xFF1E1E1E)
    val paper = if (palette.isDark) Color(0xFF2E2A26) else Color(0xFFFFFFFF)
    val softSky = if (palette.isDark) Color(0xFF242D38) else Color(0xFFEAF4FF)

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = 2.2.dp.toPx()
        val thinStroke = 1.6.dp.toPx()
        val cFloat = charFloat.dp.toPx() * 0.8f
        val mFloat = moonBob.dp.toPx() * 0.8f

        // Soft editorial backdrop blob
        drawCircle(
            color = softSky,
            radius = h * 0.43f,
            center = Offset(w * 0.50f, h * 0.50f)
        )

        // Back cloud (left)
        drawFluffyCloud(
            center = Offset(w * 0.25f, h * 0.72f + mFloat * 0.4f),
            width = w * 0.36f,
            height = h * 0.22f,
            fill = paper,
            strokeColor = ink,
            strokeWidth = thinStroke
        )

        // Crescent Moon (top-right, Evermade editorial focal point)
        val moonCx = w * 0.64f
        val moonCy = h * 0.32f + mFloat
        val moonR = h * 0.21f
        val moonPath = Path().apply {
            val outerRect = Rect(moonCx - moonR, moonCy - moonR, moonCx + moonR, moonCy + moonR)
            arcTo(outerRect, startAngleDegrees = -50f, sweepAngleDegrees = 250f, forceMoveTo = true)
            // Inner curve forming crisp crescent
            cubicTo(
                moonCx - moonR * 0.10f, moonCy + moonR * 0.55f,
                moonCx + moonR * 0.46f, moonCy + moonR * 0.02f,
                moonCx + moonR * cos(-50.0 * PI / 180.0).toFloat(),
                moonCy + moonR * sin(-50.0 * PI / 180.0).toFloat()
            )
            close()
        }
        drawPath(moonPath, color = palette.butter)
        drawPath(
            moonPath,
            color = ink,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        // Floating antigravity trail dots below character
        drawCircle(palette.coral.copy(alpha = 0.45f), radius = 3.dp.toPx(), center = Offset(w * 0.36f, h * 0.82f + cFloat * 0.3f))
        drawCircle(palette.mint.copy(alpha = 0.65f), radius = 4.dp.toPx(), center = Offset(w * 0.41f, h * 0.76f + cFloat * 0.5f))

        // Cute floating character reaching joyfully toward the crescent moon
        val bodyCx = w * 0.42f
        val bodyCy = h * 0.52f + cFloat

        // Flowing coral scarf tail behind character
        val scarfPath = Path().apply {
            moveTo(bodyCx - 4.dp.toPx(), bodyCy - 8.dp.toPx())
            quadraticTo(
                bodyCx - 24.dp.toPx(),
                bodyCy - 14.dp.toPx() - cFloat * 0.5f,
                bodyCx - 30.dp.toPx(),
                bodyCy - 2.dp.toPx() + cFloat * 0.3f
            )
        }
        drawPath(scarfPath, color = palette.coral, style = Stroke(width = 5.5.dp.toPx(), cap = StrokeCap.Round))
        drawPath(scarfPath, color = ink, style = Stroke(width = thinStroke, cap = StrokeCap.Round))

        // Legs (floating weightlessly)
        drawLine(
            ink,
            Offset(bodyCx - 5.dp.toPx(), bodyCy + 14.dp.toPx()),
            Offset(bodyCx - 15.dp.toPx(), bodyCy + 30.dp.toPx()),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
        drawLine(
            ink,
            Offset(bodyCx + 5.dp.toPx(), bodyCy + 14.dp.toPx()),
            Offset(bodyCx + 11.dp.toPx(), bodyCy + 32.dp.toPx()),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
        // Little mint shoes
        drawCircle(palette.mint, radius = 4.2.dp.toPx(), center = Offset(bodyCx - 16.dp.toPx(), bodyCy + 31.dp.toPx()))
        drawCircle(ink, radius = 4.2.dp.toPx(), center = Offset(bodyCx - 16.dp.toPx(), bodyCy + 31.dp.toPx()), style = Stroke(thinStroke))
        drawCircle(palette.mint, radius = 4.2.dp.toPx(), center = Offset(bodyCx + 12.dp.toPx(), bodyCy + 33.dp.toPx()))
        drawCircle(ink, radius = 4.2.dp.toPx(), center = Offset(bodyCx + 12.dp.toPx(), bodyCy + 33.dp.toPx()), style = Stroke(thinStroke))

        // Torso sweater (playful coral)
        val torsoRect = Size(24.dp.toPx(), 26.dp.toPx())
        drawRoundRect(
            color = palette.coral,
            topLeft = Offset(bodyCx - torsoRect.width / 2f, bodyCy - 9.dp.toPx()),
            size = torsoRect,
            cornerRadius = CornerRadius(10.dp.toPx())
        )
        drawRoundRect(
            color = ink,
            topLeft = Offset(bodyCx - torsoRect.width / 2f, bodyCy - 9.dp.toPx()),
            size = torsoRect,
            cornerRadius = CornerRadius(10.dp.toPx()),
            style = Stroke(width = stroke)
        )

        // Arms: right arm reaching up toward the crescent moon, left arm balanced outward
        drawLine(
            ink,
            Offset(bodyCx + 10.dp.toPx(), bodyCy - 3.dp.toPx()),
            Offset(bodyCx + 27.dp.toPx(), bodyCy - 18.dp.toPx()),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
        drawLine(
            ink,
            Offset(bodyCx - 10.dp.toPx(), bodyCy - 1.dp.toPx()),
            Offset(bodyCx - 23.dp.toPx(), bodyCy + 9.dp.toPx()),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )

        // Head (round paper-white editorial face)
        val headCenter = Offset(bodyCx + 2.dp.toPx(), bodyCy - 22.dp.toPx())
        val headR = 12.dp.toPx()
        drawCircle(paper, radius = headR, center = headCenter)
        drawCircle(ink, radius = headR, center = headCenter, style = Stroke(width = stroke))
        // Cute hair tuft
        val hairPath = Path().apply {
            moveTo(headCenter.x - 8.dp.toPx(), headCenter.y - 7.dp.toPx())
            quadraticTo(headCenter.x - 2.dp.toPx(), headCenter.y - 16.dp.toPx(), headCenter.x + 8.dp.toPx(), headCenter.y - 9.dp.toPx())
        }
        drawPath(hairPath, color = ink, style = Stroke(width = stroke, cap = StrokeCap.Round))
        // Happy face looking toward moon
        drawCircle(ink, radius = 1.8.dp.toPx(), center = Offset(headCenter.x + 1.dp.toPx(), headCenter.y - 1.dp.toPx()))
        drawCircle(ink, radius = 1.8.dp.toPx(), center = Offset(headCenter.x + 6.5.dp.toPx(), headCenter.y - 1.dp.toPx()))
        val charSmile = Path().apply {
            moveTo(headCenter.x + 1.5.dp.toPx(), headCenter.y + 3.5.dp.toPx())
            quadraticTo(headCenter.x + 4.dp.toPx(), headCenter.y + 6.5.dp.toPx(), headCenter.x + 6.8.dp.toPx(), headCenter.y + 3.5.dp.toPx())
        }
        drawPath(charSmile, color = ink, style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round))

        // Foreground fluffy cloud (right bottom)
        drawFluffyCloud(
            center = Offset(w * 0.72f, h * 0.77f - mFloat * 0.35f),
            width = w * 0.42f,
            height = h * 0.24f,
            fill = paper,
            strokeColor = ink,
            strokeWidth = stroke
        )

        // Twinkling 4-point stars
        drawFourPointStar(
            center = Offset(w * 0.24f, h * 0.24f),
            radius = 9.dp.toPx(),
            fill = palette.butter,
            strokeColor = ink,
            strokeWidth = thinStroke,
            scale = starPulse
        )
        drawFourPointStar(
            center = Offset(w * 0.84f, h * 0.48f),
            radius = 7.dp.toPx(),
            fill = palette.coral,
            strokeColor = ink,
            strokeWidth = thinStroke,
            scale = 1.9f - starPulse
        )
        drawFourPointStar(
            center = Offset(w * 0.56f, h * 0.56f),
            radius = 5.5.dp.toPx(),
            fill = palette.mint,
            strokeColor = ink,
            strokeWidth = thinStroke,
            scale = starPulse
        )
    }
}

/**
 * Monitor Changes empty state: happy smiling sparkle cloud with mint checkmark badge.
 */
@Composable
fun CleanWorkspaceCloudIllustration(
    modifier: Modifier = Modifier.size(width = 200.dp, height = 148.dp)
) {
    val palette = LocalPlayfulPalette.current
    val transition = rememberInfiniteTransition(label = "cleanCloud")
    val bob by transition.animateFloat(
        initialValue = -5f,
        targetValue = 5f,
        animationSpec = infiniteRepeatable(
            animation = tween(2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "cloudBob"
    )
    val twinkle by transition.animateFloat(
        initialValue = 0.72f,
        targetValue = 1.2f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "cloudTwinkle"
    )

    val ink = if (palette.isDark) Color(0xFFEBE4D8) else Color(0xFF1E1E1E)
    val paper = if (palette.isDark) Color(0xFF2E2A26) else Color(0xFFFFFFFF)

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = 2.2.dp.toPx()
        val thinStroke = 1.6.dp.toPx()
        val bobPx = bob.dp.toPx() * 0.8f

        // Soft mint halo behind cloud
        drawCircle(
            color = palette.mintTint,
            radius = h * 0.42f,
            center = Offset(w * 0.50f, h * 0.54f)
        )

        // Main fluffy smiling cloud
        val cloudCenter = Offset(w * 0.48f, h * 0.56f + bobPx)
        drawFluffyCloud(
            center = cloudCenter,
            width = w * 0.66f,
            height = h * 0.48f,
            fill = paper,
            strokeColor = ink,
            strokeWidth = stroke
        )

        // Smiling face on cloud
        val faceY = cloudCenter.y + 4.dp.toPx()
        drawCircle(ink, radius = 2.5.dp.toPx(), center = Offset(cloudCenter.x - 14.dp.toPx(), faceY))
        drawCircle(ink, radius = 2.5.dp.toPx(), center = Offset(cloudCenter.x + 14.dp.toPx(), faceY))
        drawCircle(palette.coral.copy(alpha = 0.48f), radius = 4.dp.toPx(), center = Offset(cloudCenter.x - 22.dp.toPx(), faceY + 5.dp.toPx()))
        drawCircle(palette.coral.copy(alpha = 0.48f), radius = 4.dp.toPx(), center = Offset(cloudCenter.x + 22.dp.toPx(), faceY + 5.dp.toPx()))
        val smile = Path().apply {
            moveTo(cloudCenter.x - 6.dp.toPx(), faceY + 4.dp.toPx())
            quadraticTo(cloudCenter.x, faceY + 11.dp.toPx(), cloudCenter.x + 6.dp.toPx(), faceY + 4.dp.toPx())
        }
        drawPath(smile, color = ink, style = Stroke(width = thinStroke, cap = StrokeCap.Round))

        // Mint checkmark badge floating at top-right of cloud
        val badgeCenter = Offset(w * 0.74f, h * 0.30f - bobPx * 0.5f)
        val badgeR = 16.dp.toPx()
        drawCircle(palette.mint, radius = badgeR, center = badgeCenter)
        drawCircle(ink, radius = badgeR, center = badgeCenter, style = Stroke(width = stroke))
        val check = Path().apply {
            moveTo(badgeCenter.x - 6.dp.toPx(), badgeCenter.y + 0.5.dp.toPx())
            lineTo(badgeCenter.x - 1.5.dp.toPx(), badgeCenter.y + 5.dp.toPx())
            lineTo(badgeCenter.x + 7.dp.toPx(), badgeCenter.y - 5.dp.toPx())
        }
        drawPath(check, color = Color.White, style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

        // Twinkling yellow sparkles
        drawFourPointStar(
            center = Offset(w * 0.18f, h * 0.28f),
            radius = 8.5.dp.toPx(),
            fill = palette.butter,
            strokeColor = ink,
            strokeWidth = thinStroke,
            scale = twinkle
        )
        drawFourPointStar(
            center = Offset(w * 0.85f, h * 0.66f),
            radius = 6.dp.toPx(),
            fill = palette.butter,
            strokeColor = ink,
            strokeWidth = thinStroke,
            scale = 1.9f - twinkle
        )
    }
}

/**
 * Monitor Tasks / Terminal empty state: cozy sleeping ringed planet with twinkling stars.
 */
@Composable
fun SleepingPlanetIllustration(
    modifier: Modifier = Modifier.size(width = 210.dp, height = 152.dp)
) {
    val palette = LocalPlayfulPalette.current
    val transition = rememberInfiniteTransition(label = "sleepPlanet")
    val bob by transition.animateFloat(
        initialValue = -4.5f,
        targetValue = 4.5f,
        animationSpec = infiniteRepeatable(
            animation = tween(2600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "planetBob"
    )
    val twinkle by transition.animateFloat(
        initialValue = 0.72f,
        targetValue = 1.22f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "planetTwinkle"
    )
    val zFloat by transition.animateFloat(
        initialValue = 0f,
        targetValue = -8f,
        animationSpec = infiniteRepeatable(
            animation = tween(1900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "zFloat"
    )

    val ink = if (palette.isDark) Color(0xFFEBE4D8) else Color(0xFF1E1E1E)

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = 2.2.dp.toPx()
        val thinStroke = 1.6.dp.toPx()
        val bobPx = bob.dp.toPx() * 0.8f
        val cx = w * 0.50f
        val cy = h * 0.56f + bobPx
        val planetR = h * 0.27f

        // Soft lavender/sky glow backdrop
        drawCircle(
            color = palette.lavenderTint,
            radius = h * 0.43f,
            center = Offset(w * 0.50f, h * 0.54f)
        )

        // Back half of Saturn ring
        rotate(degrees = -16f, pivot = Offset(cx, cy)) {
            drawArc(
                color = palette.butter,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(cx - planetR * 1.62f, cy - planetR * 0.42f),
                size = Size(planetR * 3.24f, planetR * 0.84f),
                style = Stroke(width = 9.dp.toPx(), cap = StrokeCap.Round)
            )
            drawArc(
                color = ink,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(cx - planetR * 1.62f, cy - planetR * 0.42f),
                size = Size(planetR * 3.24f, planetR * 0.84f),
                style = Stroke(width = thinStroke, cap = StrokeCap.Round)
            )
        }

        // Planet body (soft sky blue)
        drawCircle(color = palette.sky, radius = planetR, center = Offset(cx, cy))
        drawCircle(color = ink, radius = planetR, center = Offset(cx, cy), style = Stroke(width = stroke))

        // Sleepy closed smiling eyes ("u  u")
        val leftEye = Path().apply {
            moveTo(cx - 14.dp.toPx(), cy - 4.dp.toPx())
            quadraticTo(cx - 9.5.dp.toPx(), cy + 2.dp.toPx(), cx - 5.dp.toPx(), cy - 4.dp.toPx())
        }
        val rightEye = Path().apply {
            moveTo(cx + 5.dp.toPx(), cy - 4.dp.toPx())
            quadraticTo(cx + 9.5.dp.toPx(), cy + 2.dp.toPx(), cx + 14.dp.toPx(), cy - 4.dp.toPx())
        }
        drawPath(leftEye, color = ink, style = Stroke(width = thinStroke, cap = StrokeCap.Round))
        drawPath(rightEye, color = ink, style = Stroke(width = thinStroke, cap = StrokeCap.Round))
        // Rosy cheeks & tiny peaceful smile
        drawCircle(palette.coral.copy(alpha = 0.55f), radius = 3.5.dp.toPx(), center = Offset(cx - 16.dp.toPx(), cy + 3.dp.toPx()))
        drawCircle(palette.coral.copy(alpha = 0.55f), radius = 3.5.dp.toPx(), center = Offset(cx + 16.dp.toPx(), cy + 3.dp.toPx()))
        val peacefulSmile = Path().apply {
            moveTo(cx - 3.5.dp.toPx(), cy + 4.dp.toPx())
            quadraticTo(cx, cy + 7.5.dp.toPx(), cx + 3.5.dp.toPx(), cy + 4.dp.toPx())
        }
        drawPath(peacefulSmile, color = ink, style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round))

        // Front half of Saturn ring overlapping planet waist
        rotate(degrees = -16f, pivot = Offset(cx, cy)) {
            drawArc(
                color = palette.butter,
                startAngle = 0f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(cx - planetR * 1.62f, cy - planetR * 0.42f),
                size = Size(planetR * 3.24f, planetR * 0.84f),
                style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round)
            )
            drawArc(
                color = ink,
                startAngle = 0f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(cx - planetR * 1.62f, cy - planetR * 0.42f),
                size = Size(planetR * 3.24f, planetR * 0.84f),
                style = Stroke(width = thinStroke, cap = StrokeCap.Round)
            )
        }

        // Cute floating "Z" sleepy zigzag near top-right
        val zx = w * 0.72f
        val zy = h * 0.25f + zFloat.dp.toPx() * 0.6f
        val zPath = Path().apply {
            moveTo(zx, zy)
            lineTo(zx + 10.dp.toPx(), zy)
            lineTo(zx, zy + 11.dp.toPx())
            lineTo(zx + 10.dp.toPx(), zy + 11.dp.toPx())
        }
        drawPath(zPath, color = palette.coral, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

        // Twinkling stars
        drawFourPointStar(
            center = Offset(w * 0.22f, h * 0.26f),
            radius = 8.dp.toPx(),
            fill = palette.butter,
            strokeColor = ink,
            strokeWidth = thinStroke,
            scale = twinkle
        )
        drawFourPointStar(
            center = Offset(w * 0.83f, h * 0.62f),
            radius = 6.dp.toPx(),
            fill = palette.mint,
            strokeColor = ink,
            strokeWidth = thinStroke,
            scale = 1.9f - twinkle
        )
    }
}
