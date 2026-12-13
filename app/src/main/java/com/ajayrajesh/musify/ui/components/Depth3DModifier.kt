package com.ajayrajesh.musify.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Reusable 3D depth modifiers and tactile elevated surfaces for Musify.
 *
 * Uses Compose `graphicsLayer` with `cameraDistance` perspective, specular rim highlights,
 * and spring-animated press/tilt depression so cards, chips, and sheets feel physically layered
 * while keeping scroll physics and touch targets responsive on Android.
 */
fun Modifier.depth3DSurface(
    shape: Shape = RoundedCornerShape(16.dp),
    elevation: Dp = 8.dp,
    ambientColor: Color = Color(0x99000000),
    spotColor: Color = Color(0x88000000),
    rimColor: Color = Color.White.copy(alpha = 0.16f),
    rimWidth: Dp = 1.dp,
    tiltX: Float = 0f,
    tiltY: Float = 0f,
    scale: Float = 1f,
    translationY: Float = 0f
): Modifier = this
    .shadow(
        elevation = elevation,
        shape = shape,
        ambientColor = ambientColor,
        spotColor = spotColor
    )
    .graphicsLayer {
        cameraDistance = 14f * density
        rotationX = tiltX.coerceIn(-12f, 12f)
        rotationY = tiltY.coerceIn(-12f, 12f)
        scaleX = scale
        scaleY = scale
        this.translationY = translationY
    }
    .border(rimWidth, rimColor, shape)

@Composable
fun Tactile3DCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(16.dp),
    baseColor: Color = Color(0xFF161624),
    highlightGradient: Brush? = null,
    rimColor: Color = Color.White.copy(alpha = 0.15f),
    elevation: Dp = 8.dp,
    pressTiltX: Float = -2.2f,
    pressTiltY: Float = 2.6f,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val animScale by animateFloatAsState(
        targetValue = if (isPressed) 0.972f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 480f),
        label = "tactile3dScale"
    )
    val animTiltX by animateFloatAsState(
        targetValue = if (isPressed) pressTiltX else 0f,
        animationSpec = spring(dampingRatio = 0.74f, stiffness = 460f),
        label = "tactile3dTiltX"
    )
    val animTiltY by animateFloatAsState(
        targetValue = if (isPressed) pressTiltY else 0f,
        animationSpec = spring(dampingRatio = 0.74f, stiffness = 460f),
        label = "tactile3dTiltY"
    )
    val animLift by animateFloatAsState(
        targetValue = if (isPressed) 3f else 0f,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 500f),
        label = "tactile3dLift"
    )

    val clickMod = if (onClick != null) {
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick
        )
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .depth3DSurface(
                shape = shape,
                elevation = if (isPressed) (elevation * 0.5f).coerceAtLeast(2.dp) else elevation,
                rimColor = if (isPressed) rimColor.copy(alpha = (rimColor.alpha * 1.35f).coerceAtMost(0.45f)) else rimColor,
                tiltX = animTiltX,
                tiltY = animTiltY,
                scale = animScale,
                translationY = animLift
            )
            .clip(shape)
            .background(
                highlightGradient ?: Brush.verticalGradient(
                    listOf(baseColor.copy(alpha = 1f), baseColor.copy(alpha = 0.88f))
                )
            )
            .then(clickMod),
        content = content
    )
}

@Composable
fun SpecularSheenOverlay(
    modifier: Modifier = Modifier,
    topAlpha: Float = 0.14f,
    bottomAlpha: Float = 0.0f
) {
    Box(
        modifier = modifier.background(
            Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = topAlpha),
                    Color.Transparent,
                    Color.Black.copy(alpha = (bottomAlpha + 0.24f).coerceAtMost(0.65f))
                )
            )
        )
    )
}
