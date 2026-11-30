package com.connectpay.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.connectpay.app.ui.theme.BrandAccentTeal
import com.connectpay.app.ui.theme.BrandNavyDeep

@Composable
fun ConnectPayLogo(
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    containerColor: Color = BrandNavyDeep,
    markColor: Color = Color.White,
    accentColor: Color = BrandAccentTeal,
    showContainer: Boolean = true,
) {
    val content: @Composable () -> Unit = {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            val s = minOf(w, h)
            val strokeC = s * 0.145f
            val strokeP = s * 0.128f

            // Geometric C-arc
            val arcRadius = s * 0.305f
            val centerX = s * 0.485f
            val centerY = s * 0.50f
            drawArc(
                color = markColor,
                startAngle = 44f,
                sweepAngle = 272f,
                useCenter = false,
                topLeft = Offset(centerX - arcRadius, centerY - arcRadius),
                size = Size(arcRadius * 2f, arcRadius * 2f),
                style = Stroke(width = strokeC, cap = StrokeCap.Round),
            )

            // Interlocking geometric P settlement link
            val stemX = s * 0.485f
            val topY = s * 0.30f
            val midY = s * 0.57f
            val bottomY = s * 0.70f
            val loopRightX = s * 0.68f
            val loopRadius = (midY - topY) / 2f

            val pPath = Path().apply {
                moveTo(stemX, bottomY)
                lineTo(stemX, topY)
                lineTo(loopRightX, topY)
                arcTo(
                    rect = androidx.compose.ui.geometry.Rect(
                        left = loopRightX - loopRadius,
                        top = topY,
                        right = loopRightX + loopRadius,
                        bottom = midY,
                    ),
                    startAngleDegrees = -90f,
                    sweepAngleDegrees = 180f,
                    forceMoveTo = false,
                )
                lineTo(stemX, midY)
            }
            drawPath(
                path = pPath,
                color = accentColor,
                style = Stroke(
                    width = strokeP,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        }
    }

    if (showContainer) {
        Surface(
            modifier = modifier.size(size),
            shape = RoundedCornerShape(percent = 28),
            color = containerColor,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                content()
            }
        }
    } else {
        Box(modifier = modifier.size(size)) {
            content()
        }
    }
}

@Composable
fun ConnectPayWordmark(
    modifier: Modifier = Modifier,
    logoSize: Dp = 34.dp,
    textStyle: TextStyle = MaterialTheme.typography.titleLarge,
    accentTextColor: Color = MaterialTheme.colorScheme.primary,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ConnectPayLogo(size = logoSize)
        Text(
            text = buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    append("Connect")
                }
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = accentTextColor)) {
                    append("Pay")
                }
            },
            style = textStyle,
        )
    }
}
