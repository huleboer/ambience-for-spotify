package io.github.huleboer.hearth

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin

/**
 * The backgrounds of the store edition, which may not put anything on top of YouTube. The app draws them itself, so there is nothing to
 * download and nobody else's work in them.
 */
enum class Scene(val label: String, val help: String) {
    FIRE("Fireplace", "Flames and sparks over glowing logs."),
    SNOW("Snowy night", "Snow that falls over a spruce forest."),
    AURORA("Northern lights", "Green and violet lights over the mountains."),
    STARS("Space", "A slow journey between the stars."),
}

/** Half as often as the screen can show it, which spares small devices and looks the same for something this slow. */
@Composable
internal fun SceneView(scene: Scene, modifier: Modifier, moving: Boolean = true) {
    var time by remember { mutableFloatStateOf(100f) }
    if (moving) LaunchedEffect(scene) {
        var last = withFrameNanos { it }
        while (true) withFrameNanos { now -> if (now - last >= 30_000_000) { time += ((now - last) / 1e9f).coerceAtMost(.1f); last = now } }
    }
    val sprites = remember { Sprites() }
    // What stands still is painted once. Drawing the forest anew for each picture took most of the time.
    Spacer(modifier.drawWithCache {
        fun still(paint: DrawScope.() -> Unit) = ImageBitmap(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1)).also { CanvasDrawScope().draw(this, layoutDirection, Canvas(it), size, paint) }
        val back = when (scene) { Scene.SNOW -> still { snowyForest(sprites) }; Scene.AURORA -> still { sky(0xFF030713, 0xFF081a2c, 0xFF0F3038) }; else -> null }
        val front = if (scene == Scene.AURORA) still { mountains() } else null
        onDrawBehind {
            back?.let { drawImage(it) }
            when (scene) { Scene.FIRE -> fire(time, sprites); Scene.SNOW -> snow(time, sprites); Scene.AURORA -> aurora(time, sprites, front!!); Scene.STARS -> stars(time, sprites) }
        }
    })
}

/** Soft dots of light, painted once and then copied. */
private class Sprites {
    private fun glow(color: Color, core: Float = 0f): ImageBitmap = ImageBitmap(96, 96).also { image ->
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(96f, 96f)) {
            drawCircle(Brush.radialGradient(0f to color, core to color, .5f to color.copy(alpha = color.alpha * .38f), 1f to color.copy(alpha = 0f), center = Offset(48f, 48f), radius = 48f), 48f)
        }
    }
    val flames = listOf(0xFFFFE9A8, 0xFFFFC04D, 0xFFFF9326, 0xFFF0600F, 0xFFB8330A, 0xFF5E1606).map { glow(Color(it)) }
    val white = glow(Color.White, .15f)
    val green = glow(Color(0xFF37E8A0))
    val violet = glow(Color(0xFF8A5CF0))
    val blue = glow(Color(0xFF3F6BD8))
}

/** Always the same number from 0 to 1 for the same [n]. */
private fun chance(n: Int): Float { val x = sin(n * 127.1 + 11.7) * 43758.5453; return (x - floor(x)).toFloat() }
private fun wave(x: Double) = sin(x).toFloat()
private fun Float.part() = this - floor(this)

private fun DrawScope.glow(image: ImageBitmap, x: Float, y: Float, w: Float, h: Float, alpha: Float, mode: BlendMode = BlendMode.Plus) = drawImage(
    image, srcSize = IntSize(96, 96), dstOffset = IntOffset((x - w / 2).toInt(), (y - h / 2).toInt()), dstSize = IntSize(w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1)),
    alpha = alpha.coerceIn(0f, 1f), blendMode = mode,
)

private fun DrawScope.fire(t: Float, s: Sprites) {
    val w = size.width
    val h = size.height
    val flicker = .85f + .08f * wave(t * 7.3) + .07f * wave(t * 12.1)
    drawRect(Color(0xFF0D0705))
    // Stones behind the fire, lit by it.
    val rows = 7
    for (row in 0 until rows) {
        val tall = h * .8f / rows
        for (i in -1..7) {
            val n = row * 31 + i
            val wide = w / 7
            val x = (i + if (row % 2 == 0) 0f else .5f) * wide
            val y = row * tall
            val near = (1 - kotlin.math.abs(x + wide / 2 - w / 2) / (w * .62f)).coerceIn(0f, 1f) * (.25f + .75f * row / rows)
            drawRoundRect(lerp(Color(0xFF150C08), Color(0xFF7A3414), near * flicker * (.55f + .3f * chance(n))), Offset(x + 4, y + 4), Size(wide - 8, tall - 8), CornerRadius(h * .025f))
        }
    }
    drawRect(Brush.verticalGradient(0f to Color(0xFF241009), 1f to Color(0xFF0D0705), startY = h * .8f, endY = h), Offset(0f, h * .8f), Size(w, h * .2f))
    val floor = h * .85f
    glow(s.flames[3], w / 2, floor - h * .12f, w * .95f, h * 1.1f, .34f * flicker)
    // The logs at the back, the flames, and the logs in front.
    fun log(x: Float, y: Float, long: Float, turn: Float, dark: Boolean) = rotate(turn, Offset(x, y)) {
        val thick = h * .075f
        drawRoundRect(
            Brush.verticalGradient(listOf(if (dark) Color(0xFF5A2410) else Color(0xFF6E2D12), Color(0xFF1C0D07), Color(0xFF3A1508)), y - thick / 2, y + thick / 2),
            Offset(x - long / 2, y - thick / 2), Size(long, thick), CornerRadius(thick / 2),
        )
        for (k in 0..6) glow(s.flames[2], x - long * .42f + k * long * .14f, y + thick * .22f * wave(k * 2.4), long * .12f, thick * .5f, .35f + .3f * wave(t * 1.7 + k * 1.9))
    }
    log(w * .46f, floor - h * .05f, w * .34f, -9f, true)
    log(w * .55f, floor - h * .055f, w * .32f, 11f, true)
    val count = 130
    for (i in 0 until count) {
        val speed = .55f + .5f * chance(i)
        val turn = t * speed + chance(i + 500) * 9
        val life = turn.part()
        val n = i + 977 * floor(turn).toInt()
        val from = (chance(n) + chance(n + 71)) / 2 - .5f // most in the middle
        val high = h * (.62f - .85f * kotlin.math.abs(from)) * (.65f + .5f * chance(n + 13))
        val sway = wave(t * 2.1 + from * 7 + life * 4.0) * w * .018f * life + wave(t * .7) * w * .012f * life
        val x = w / 2 + from * w * .46f * (1 - .55f * life) + sway
        val y = floor - h * .02f - life * high
        val big = h * (.15f + .06f * chance(n + 29)) * (1 - life * .72f)
        val stage = (life * 1.15f + kotlin.math.abs(from) * .5f) * 5
        glow(s.flames[stage.toInt().coerceIn(0, 5)], x, y, big * .78f, big * 1.7f, .42f * (1 - life).pow(.7f) * (life * 9).coerceAtMost(1f))
    }
    log(w * .5f, floor + h * .015f, w * .42f, 2f, false)
    for (i in 0 until 16) {
        val turn = t * (.16f + .14f * chance(i + 40)) + chance(i + 90) * 5
        val life = turn.part()
        val n = i + 331 * floor(turn).toInt()
        val x = w * (.38f + .24f * chance(n)) + wave(t * 1.4 + i) * w * .025f * (1 + life)
        glow(s.flames[1], x, floor - life * h * .95f, h * .011f, h * .011f, (1 - life) * .9f)
    }
}

private fun DrawScope.sky(top: Long, middle: Long, bottom: Long) = drawRect(Brush.verticalGradient(listOf(Color(top), Color(middle), Color(bottom))))

private fun DrawScope.twinkling(t: Float, s: Sprites, count: Int, down: Float) {
    for (i in 0 until count) {
        val big = size.height * (.004f + .007f * chance(i + 3).pow(3))
        glow(s.white, chance(i) * size.width, chance(i + 1000) * size.height * down, big, big, .35f + .25f * chance(i + 7) + .25f * wave(t * (.5 + chance(i + 9)) + i))
    }
}

private fun DrawScope.hill(base: Float, high: Float, seed: Int, color: Color) {
    val path = Path().apply {
        moveTo(0f, size.height)
        for (i in 0..60) {
            val x = i / 60.0
            lineTo((x * size.width).toFloat(), size.height * (base - high * (.5f + .3f * wave(x * 5 + seed) + .14f * wave(x * 13 + seed * 2) + .06f * wave(x * 31 + seed * 3))))
        }
        lineTo(size.width, size.height); close()
    }
    drawPath(path, color)
}

private fun DrawScope.spruce(x: Float, foot: Float, tall: Float, tree: Color, snow: Color) {
    val path = Path()
    for (k in 0..3) {
        val top = foot - tall * (1 - k * .2f)
        val low = foot - tall * (.62f - k * .2f)
        val wide = tall * (.11f + k * .055f)
        path.moveTo(x, top); path.lineTo(x + wide, low); path.lineTo(x - wide, low); path.close()
    }
    drawPath(path, tree)
    for (k in 0..3) {
        val top = foot - tall * (1 - k * .2f)
        val wide = tall * (.05f + k * .028f)
        drawPath(Path().apply { moveTo(x, top); lineTo(x - wide, top + tall * .17f); lineTo(x - wide * .1f, top + tall * .12f); close() }, snow)
    }
}

private fun DrawScope.snowyForest(s: Sprites) {
    val w = size.width
    val h = size.height
    sky(0xFF060B1C, 0xFF14264A, 0xFF3A5480)
    glow(s.white, w * .78f, h * .2f, h * .75f, h * .75f, .16f)
    drawCircle(Color(0xFFF3EFE0), h * .045f, Offset(w * .78f, h * .2f))
    hill(.78f, .2f, 2, Color(0xFF23395F))
    hill(.86f, .14f, 5, Color(0xFF3D5782))
    for (i in 0 until 26) spruce(w * (i + .7f * chance(i + 60)) / 25, h * (.86f + .03f * chance(i + 61)), h * (.13f + .1f * chance(i + 62)), Color(0xFF0E1D33), Color(0xFF8FA9CC))
    hill(.97f, .12f, 9, Color(0xFFAFC3DF))
    for (i in 0 until 9) if (i !in 3..5) spruce(w * (i + .5f * chance(i + 80)) / 8.4f, h * (.98f + .03f * chance(i + 81)), h * (.34f + .16f * chance(i + 82)), Color(0xFF08131F), Color(0xFFC3D3E8))
}

private fun DrawScope.snow(t: Float, s: Sprites) {
    val w = size.width
    val h = size.height
    twinkling(t, s, 50, .45f)
    for (i in 0 until 170) {
        val near = chance(i + 200).pow(2) // most of them are far away
        val fall = (t * (.035f + .1f * near) + chance(i)).part()
        val x = (chance(i + 400) + t * .006f * (1 + near) + .012f * wave(t * (.4 + near * .5) + i)).part()
        val big = h * (.007f + .016f * near)
        glow(s.white, x * w, (fall * 1.06f - .03f) * h, big, big, .45f + .5f * near, BlendMode.SrcOver)
    }
}

private fun DrawScope.mountains() {
    hill(.84f, .24f, 3, Color(0xFF0A1722))
    hill(.93f, .15f, 7, Color(0xFF060E16))
    // A lake that gives the light back.
    drawRect(Brush.verticalGradient(listOf(Color(0xFF0D3434), Color(0xFF040A10)), size.height * .88f, size.height), Offset(0f, size.height * .88f), Size(size.width, size.height * .12f))
}

private fun DrawScope.aurora(t: Float, s: Sprites, mountains: ImageBitmap) {
    val w = size.width
    val h = size.height
    twinkling(t, s, 110, .75f)
    for (band in 0..2) {
        val strips = 48
        for (i in 0..strips) {
            val x = i.toDouble() / strips
            val foot = h * (.5f - band * .1f + .08f * wave(x * 5 + t * .11 + band * 2) + .035f * wave(x * 12 - t * .17 + band))
            val shine = (.45f + .35f * wave(x * 9 - t * .33 + band * 1.7) + .2f * wave(x * 23 + t * .52)).coerceIn(0f, 1f) * (.55f + .45f * wave(t * .13 + band * 2.1 + x * 2).coerceAtLeast(-.6f))
            val tall = h * (.34f + .16f * wave(x * 7 + t * .21 + band))
            glow(s.green, (x * w).toFloat(), foot - tall * .32f, w * .062f, tall, .28f * shine)
            glow(s.violet, (x * w).toFloat(), foot - tall * .75f, w * .07f, tall * .9f, .17f * shine)
        }
    }
    drawImage(mountains)
    for (i in 0 until 26) glow(s.green, w * (chance(i) + .01f * wave(t * .5 + i)), h * (.895f + .1f * chance(i + 5)), w * (.08f + .1f * chance(i + 6)), h * .008f, .16f + .12f * wave(t * .8 + i * 1.3))
}

private fun DrawScope.stars(t: Float, s: Sprites) {
    val w = size.width
    val h = size.height
    sky(0xFF020308, 0xFF060716, 0xFF020308)
    for (i in 0 until 9) {
        val image = if (i % 3 == 0) s.violet else s.blue
        glow(image, w * (.12f + .8f * chance(i + 20)) + wave(t * .03 + i) * w * .03f, h * (.75f - .55f * i / 8f + .15f * wave(i * 2.2)), w * (.35f + .25f * chance(i + 22)), h * (.45f + .3f * chance(i + 23)), .11f + .03f * wave(t * .1 + i))
    }
    twinkling(t, s, 90, 1f)
    // Towards you, slowly.
    for (i in 0 until 150) {
        val turn = t * .022f + chance(i)
        val life = turn.part()
        val n = i + 613 * floor(turn).toInt()
        val far = 1 / (1.05f - life)
        val x = w / 2 + (chance(n) - .5f) * w * .32f * far
        val y = h / 2 + (chance(n + 1) - .5f) * h * .32f * far
        val big = h * (.003f + .0022f * far).coerceAtMost(.03f)
        if (x in -big..w + big && y in -big..h + big) glow(s.white, x, y, big, big, (life * 5).coerceAtMost(1f) * .9f)
    }
}
