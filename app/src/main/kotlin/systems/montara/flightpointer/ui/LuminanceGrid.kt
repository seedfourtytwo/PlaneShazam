package systems.montara.flightpointer.ui

import java.nio.ByteBuffer

/**
 * How bright the camera image is, coarsely, everywhere on it.
 *
 * The marks drawn over an aircraft have to read against whatever is behind
 * them, and that swings from blown-out cloud to a night sky to a dark roofline
 * as the phone moves. One colour cannot win against all of them, so the overlay
 * asks this grid how bright the image is where it is about to draw, and picks
 * its colours from that.
 *
 * Built from the luma (Y) plane of a small analysis stream, a few times a
 * second: a grid of cell averages is all a colour choice needs, and it costs
 * next to nothing. Stored in the sensor's own orientation, with the rotation
 * that turns it upright, so building it never has to rotate anything.
 *
 * Nothing here knows about Android: it is arithmetic on a byte buffer, so it is
 * checkable without a camera.
 *
 * @param values cell averages, 0 black to 1 white, row-major in sensor
 *   orientation
 * @param rotationDegrees clockwise rotation from the sensor image to the image
 *   as displayed: 0, 90, 180 or 270
 */
internal class LuminanceGrid(
    val columns: Int,
    val rows: Int,
    private val values: FloatArray,
    val rotationDegrees: Int,
) {
    init {
        require(columns > 0 && rows > 0 && values.size == columns * rows) { "grid is $columns x $rows" }
        require(rotationDegrees in RIGHT_ANGLES) { "rotation must be a right angle, was $rotationDegrees" }
    }

    /**
     * Brightness around a point on the displayed image, 0 to 1.
     *
     * [x] and [y] are normalised to the displayed image — the same coordinates
     * the engine hands over for each aircraft — and are clamped, so an aircraft
     * just off the edge reads the edge. Averaged over the cell it falls in and
     * its neighbours: the outline is larger than one cell, and a single cell
     * can be one bright window in a dark wall.
     */
    fun at(x: Float, y: Float): Float {
        val cx = x.coerceIn(0f, 1f)
        val cy = y.coerceIn(0f, 1f)
        // Displayed point back to sensor coordinates, undoing a clockwise turn.
        val (u, v) = when (rotationDegrees) {
            90 -> cy to 1f - cx
            180 -> 1f - cx to 1f - cy
            270 -> 1f - cy to cx
            else -> cx to cy
        }
        val col = (u * columns).toInt().coerceIn(0, columns - 1)
        val row = (v * rows).toInt().coerceIn(0, rows - 1)
        var sum = 0f
        var count = 0
        for (r in (row - 1).coerceAtLeast(0)..(row + 1).coerceAtMost(rows - 1)) {
            for (c in (col - 1).coerceAtLeast(0)..(col + 1).coerceAtMost(columns - 1)) {
                sum += values[r * columns + c]
                count++
            }
        }
        return sum / count
    }

    /**
     * This grid eased towards [previous] by [keep], so a single odd frame — the
     * exposure hunting, a bird — does not flip every mark's colour.
     */
    fun smoothedWith(previous: LuminanceGrid?, keep: Float = SMOOTHING): LuminanceGrid {
        if (previous == null || previous.columns != columns || previous.rows != rows ||
            previous.rotationDegrees != rotationDegrees
        ) {
            return this
        }
        val blended = FloatArray(values.size) { i -> previous.values[i] * keep + values[i] * (1f - keep) }
        return LuminanceGrid(columns, rows, blended, rotationDegrees)
    }

    companion object {
        private val RIGHT_ANGLES = setOf(0, 90, 180, 270)

        /** How much of the previous grid survives each new one. */
        const val SMOOTHING: Float = 0.6f

        /** Cells across the long (sensor) side. */
        const val COLUMNS: Int = 16

        /** Cells across the short side. */
        const val ROWS: Int = 12

        /**
         * Pixels sampled per cell along each axis. A 640-wide stream in 16 cells
         * is 40 pixels a cell; eight samples of it is plenty for an average, and
         * keeps the work to a couple of thousand reads a frame.
         */
        private const val SAMPLES_PER_CELL: Int = 8

        /**
         * Cell averages from a luma plane as CameraX delivers it: [width] by
         * [height] pixels, each row [rowStride] bytes apart and each pixel
         * [pixelStride] bytes from the next. Luma bytes are unsigned.
         */
        fun fromLuma(
            luma: ByteBuffer,
            width: Int,
            height: Int,
            rowStride: Int,
            pixelStride: Int,
            rotationDegrees: Int,
            columns: Int = COLUMNS,
            rows: Int = ROWS,
        ): LuminanceGrid {
            val values = FloatArray(columns * rows)
            for (row in 0 until rows) {
                for (col in 0 until columns) {
                    var sum = 0
                    var count = 0
                    for (sy in 0 until SAMPLES_PER_CELL) {
                        val y = ((row + (sy + 0.5f) / SAMPLES_PER_CELL) * height / rows).toInt()
                            .coerceIn(0, height - 1)
                        for (sx in 0 until SAMPLES_PER_CELL) {
                            val x = ((col + (sx + 0.5f) / SAMPLES_PER_CELL) * width / columns).toInt()
                                .coerceIn(0, width - 1)
                            sum += luma.get(y * rowStride + x * pixelStride).toInt() and 0xFF
                            count++
                        }
                    }
                    values[row * columns + col] = sum / (count * 255f)
                }
            }
            return LuminanceGrid(columns, rows, values, rotationDegrees.mod(360))
        }
    }
}
