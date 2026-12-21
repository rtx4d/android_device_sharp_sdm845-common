/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.veilview

/**
 * Builds the full resolution VeilView overlay from a quarter resolution pattern.
 *
 * Every pattern pixel only carries one bit per channel (0 or 255). Each one becomes a 4x4 block
 * whose rows alternate between two levels, and edges between differently coloured areas get extra
 * levels. This follows the stock Sharp implementation for panels without fake colour processing.
 *
 * The overlay is blended premultiplied with alpha 0xe4, so the level lands in the top bits of the
 * composed pixel and the content below only adds 0..27. The VeilView IGC table of the display mode
 * decodes both, so the levels must reach the panel unchanged: no premultiplying by alpha, no
 * filtering, no dithering.
 */
object PatternGenerator {
    private const val ALPHA = 0xe4

    fun generate(width: Int, height: Int, pattern: IntArray): IntArray {
        val ow = width * 4
        val oh = height * 4
        val bits = codes(width, height, pattern)

        // One level per channel, packed as 0x00RRGGBB in an int per output pixel
        val r = IntArray(ow * oh)
        val g = IntArray(ow * oh)
        val b = IntArray(ow * oh)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val code = bits[y * width + x]
                val cr = (code shr 2 and 1) shl 5
                val cg = (code shr 1 and 1) shl 5
                val cb = (code and 1) shl 5
                for (row in 4 * y until 4 * y + 4) {
                    val flip = if (row % 2 == 1) 0xa0 else 0
                    val base = row * ow + 4 * x
                    for (i in 0 until 4) {
                        r[base + i] = cr xor flip
                        g[base + i] = cg xor flip
                        b[base + i] = cb xor flip
                    }
                }
            }
        }

        markHorizontalEdges(ow, oh, r, g, b)
        markVerticalEdges(ow, oh, r, g, b)

        // RGBA_8888 bytes in memory order, taken as premultiplied as they are
        val out = IntArray(ow * oh)
        for (i in out.indices) {
            out[i] = (ALPHA shl 24) or (level(b[i]) shl 16) or (level(g[i]) shl 8) or level(r[i])
        }
        return out
    }

    /** 3-bit colour codes; the first row is forced white and the last one black. */
    private fun codes(width: Int, height: Int, pattern: IntArray): IntArray {
        val codes = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                codes[y * width + x] =
                    when (y) {
                        0 -> 7
                        height - 1 -> 0
                        else -> {
                            val p = pattern[y * width + x]
                            (p shr 23 and 1 shl 2) or (p shr 15 and 1 shl 1) or (p shr 7 and 1)
                        }
                    }
            }
        }
        return codes
    }

    private fun codeOf(r: Int, g: Int, b: Int) =
        (r shr 3 and 4) or (g shr 4 and 2) or (b shr 5 and 1)

    private fun markHorizontalEdges(ow: Int, oh: Int, r: IntArray, g: IntArray, b: IntArray) {
        for (row in 0 until oh) {
            val base = row * ow
            for (x in ow - 1 downTo 1) {
                val p = base + x - 1
                val c = base + x
                if (r[p] shr 6 and 1 != 0) continue
                if (codeOf(r[p], g[p], b[p]) == codeOf(r[c], g[c], b[c])) continue
                if (r[c] and 0x20 == 0) r[c] = r[c] or 0x60
                if (g[c] and 0x20 == 0) g[c] = g[c] or 0x60
                if (b[c] and 0x20 == 0) b[c] = b[c] or 0x60
            }
        }
    }

    private fun markVerticalEdges(ow: Int, oh: Int, r: IntArray, g: IntArray, b: IntArray) {
        if (oh <= 2) return
        for (x in 0 until ow) {
            for (row in oh - 1 downTo 2) {
                val c = row * ow + x
                val m1 = c - ow
                val m2 = m1 - ow
                if (b[c] shr 6 and 1 != 0) continue
                val any = r[m2] or g[m2] or b[m2] or r[m1] or g[m1] or b[m1] or r[c] or g[c]
                if (any shr 6 and 1 != 0) continue
                val above = codeOf(r[m2], g[m2], b[m2])
                val here = codeOf(r[c], g[c], b[c])
                if (above == here) continue
                when {
                    above == 7 && here == 0 -> orAll(m2, 0x20, r, g, b)
                    above == 0 && here == 7 -> {
                        orAll(m2, 0x60, r, g, b)
                        orAll(m1, 0x60, r, g, b)
                    }
                    (above == 7 && here == 4) ||
                        (above == 0 && here == 6) ||
                        (above == 7 && here == 6) ||
                        (above == 6 && here == 0) -> orAll(m1, 0x40, r, g, b)
                    above == 7 && here == 1 -> orAll(m1, 0x20, r, g, b)
                    above == 0 && here == 3 -> Unit
                    else -> {
                        orUnset(m2, r, g, b)
                        orUnset(m1, r, g, b)
                    }
                }
            }
        }
    }

    private fun orAll(i: Int, v: Int, r: IntArray, g: IntArray, b: IntArray) {
        r[i] = r[i] or v
        g[i] = g[i] or v
        b[i] = b[i] or v
    }

    private fun orUnset(i: Int, r: IntArray, g: IntArray, b: IntArray) {
        if (r[i] and 0x20 == 0) r[i] = r[i] or 0x60
        if (g[i] and 0x20 == 0) g[i] = g[i] or 0x60
        if (b[i] and 0x20 == 0) b[i] = b[i] or 0x60
    }

    private fun level(v: Int) =
        when (v) {
            0x40 -> 0xa0
            0x60 -> 0xe0
            0x80 -> 0x40
            0xa0 -> 0x60
            0xc0 -> 0xa0
            else -> v
        } and 0xff
}
