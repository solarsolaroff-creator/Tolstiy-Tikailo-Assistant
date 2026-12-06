package com.tolstiy.tikailo

import android.graphics.Outline
import android.graphics.Path
import android.os.Build
import android.view.View
import android.view.ViewOutlineProvider
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

enum class BubbleShape(val title: String) {
    CIRCLE("Круг"),
    ROUNDED_SQUARE("Скруглённый квадрат"),
    SQUIRCLE("Сквиркл"),
    SQUARE("Квадрат"),
    DIAMOND("Ромб"),
    HEXAGON("Шестиугольник"),
    OCTAGON("Восьмиугольник"),
    TEARDROP("Капля"),
    LEAF("Лист");

    fun outlineProvider(): ViewOutlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            val w = view.width
            val h = view.height
            if (w <= 0 || h <= 0) return
            val s = min(w, h).toFloat()
            val left = ((w - s) / 2f).toInt()
            val top = ((h - s) / 2f).toInt()
            val right = left + s.toInt()
            val bottom = top + s.toInt()

            when (this@BubbleShape) {
                CIRCLE -> outline.setOval(left, top, right, bottom)
                ROUNDED_SQUARE -> outline.setRoundRect(left, top, right, bottom, s * 0.22f)
                SQUIRCLE -> outline.setRoundRect(left, top, right, bottom, s * 0.35f)
                SQUARE -> outline.setRect(left, top, right, bottom)
                TEARDROP -> {
                    val path = teardropPath(left.toFloat(), top.toFloat(), s)
                    setPathCompat(outline, path)
                }
                DIAMOND -> {
                    val path = polygonPath(left.toFloat(), top.toFloat(), s, 4, rotated = true)
                    setPathCompat(outline, path)
                }
                HEXAGON -> {
                    val path = polygonPath(left.toFloat(), top.toFloat(), s, 6, rotated = false)
                    setPathCompat(outline, path)
                }
                OCTAGON -> {
                    val path = polygonPath(left.toFloat(), top.toFloat(), s, 8, rotated = false)
                    setPathCompat(outline, path)
                }
                LEAF -> {
                    val path = leafPath(left.toFloat(), top.toFloat(), s)
                    setPathCompat(outline, path)
                }
            }
        }
    }

    companion object {
        fun fromName(name: String?): BubbleShape {
            return entries.firstOrNull { it.name == name } ?: CIRCLE
        }

        private fun setPathCompat(outline: Outline, path: Path) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                outline.setPath(path)
            } else {
                @Suppress("DEPRECATION")
                outline.setConvexPath(path)
            }
        }

        private fun polygonPath(left: Float, top: Float, size: Float, sides: Int, rotated: Boolean): Path {
            val cx = left + size / 2f
            val cy = top + size / 2f
            val r = size / 2f
            val startAngle = if (rotated) -Math.PI / 2.0 else -Math.PI / 2.0 - Math.PI / sides
            val path = Path()
            for (i in 0 until sides) {
                val a = startAngle + 2.0 * Math.PI * i / sides
                val x = cx + (r * cos(a)).toFloat()
                val y = cy + (r * sin(a)).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            return path
        }

        private fun teardropPath(left: Float, top: Float, size: Float): Path {
            // Rounded bottom with a pointy top-right-ish feel; but keep convex for outline compatibility.
            // Use a simple symmetric "drop": circle-ish bottom + rounded top.
            val cx = left + size / 2f
            val cy = top + size / 2f
            val r = size / 2f
            val path = Path()
            // Approximate as an 8-sided rounded-ish polygon for convexity/simplicity.
            val points = listOf(
                Pair(cx, top),                    // top
                Pair(left + size * 0.85f, top + size * 0.15f),
                Pair(left + size, cy),            // right
                Pair(left + size * 0.85f, top + size * 0.85f),
                Pair(cx, top + size),             // bottom
                Pair(left + size * 0.15f, top + size * 0.85f),
                Pair(left, cy),                   // left
                Pair(left + size * 0.15f, top + size * 0.15f)
            )
            points.forEachIndexed { i, (x, y) ->
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            return path
        }

        private fun leafPath(left: Float, top: Float, size: Float): Path {
            // Convex leaf-like diamond with softer horizontal points.
            val path = Path()
            val cx = left + size / 2f
            val topY = top
            val bottomY = top + size
            val leftX = left
            val rightX = left + size
            val midY = top + size / 2f
            path.moveTo(cx, topY)
            path.lineTo(rightX, midY)
            path.lineTo(cx, bottomY)
            path.lineTo(leftX, midY)
            path.close()
            // Make it more leaf-like by stretching horizontally a bit? It's a diamond; keep convex.
            return path
        }
    }
}
