// Adapted from the SukiSU floating navigation implementation.
package dev.daji.designkit.ui.animation

import android.annotation.SuppressLint
import android.graphics.RuntimeShader
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.toArgb

/**
 * Shared by the visible row and the tint capture. Drive both highlights from the same
 * indicator spring so a fast tap, a cancelled drag and keyboard selection all settle together.
 * Constructed only when the caller has checked runtime shader support.
 */
@SuppressLint("NewApi")
internal class InteractiveHighlight(
    progress: () -> Float,
    center: (Size) -> Offset,
) {
    private val shader = RuntimeShader(
        """
        layout(color) uniform half4 color;
        uniform float radius;
        uniform float2 position;

        half4 main(float2 coord) {
            float dist = distance(coord, position);
            return color * (1.0 - smoothstep(radius * 0.5, radius, dist));
        }
        """,
    )
    private val brush = ShaderBrush(shader)

    val modifier = Modifier.drawWithContent {
        val amount = progress().coerceIn(0f, 1f)
        if (amount > 0f) {
            drawRect(Color.White.copy(alpha = 0.06f * amount), blendMode = BlendMode.Plus)
            val position = center(size)
            shader.setColorUniform("color", Color.White.copy(alpha = 0.12f * amount).toArgb())
            shader.setFloatUniform("radius", (size.minDimension * 1.2f).coerceAtLeast(1f))
            shader.setFloatUniform("position", position.x, position.y)
            drawRect(brush, blendMode = BlendMode.Plus)
        }
        drawContent()
    }
}
