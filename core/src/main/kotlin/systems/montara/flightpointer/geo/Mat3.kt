package systems.montara.flightpointer.geo

/**
 * A 3x3 matrix, stored row by row: [m01] is row 0, column 1.
 *
 * Only what this package needs — multiply a vector, transpose, pull out a
 * column. It exists to carry the device orientation that Android's
 * `SensorManager.getRotationMatrixFromVector` produces, which is a row-major
 * 3x3 rotation taking device coordinates into world (ENU) coordinates.
 */
data class Mat3(
    val m00: Double,
    val m01: Double,
    val m02: Double,
    val m10: Double,
    val m11: Double,
    val m12: Double,
    val m20: Double,
    val m21: Double,
    val m22: Double,
) {
    /** Matrix times column vector. */
    operator fun times(v: Vec3): Vec3 =
        Vec3(
            m00 * v.x + m01 * v.y + m02 * v.z,
            m10 * v.x + m11 * v.y + m12 * v.z,
            m20 * v.x + m21 * v.y + m22 * v.z,
        )

    /** Rows become columns. For a rotation matrix this is also its inverse. */
    fun transpose(): Mat3 = Mat3(m00, m10, m20, m01, m11, m21, m02, m12, m22)

    /**
     * Column [index] (0, 1 or 2) as a vector.
     *
     * For a rotation matrix the columns are the images of the basis vectors, so
     * column 0 of a device-to-world matrix is the device's x axis in world
     * coordinates.
     */
    fun column(index: Int): Vec3 =
        when (index) {
            0 -> Vec3(m00, m10, m20)
            1 -> Vec3(m01, m11, m21)
            2 -> Vec3(m02, m12, m22)
            else -> throw IllegalArgumentException("column index must be 0, 1 or 2, was $index")
        }

    companion object {
        val IDENTITY: Mat3 = Mat3(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)

        /**
         * Build from nine values in row order, the layout Android's
         * `SensorManager` rotation matrices use.
         */
        fun ofRowMajor(values: DoubleArray): Mat3 {
            require(values.size == 9) { "a 3x3 matrix needs exactly 9 values, got ${values.size}" }
            return Mat3(
                values[0], values[1], values[2],
                values[3], values[4], values[5],
                values[6], values[7], values[8],
            )
        }
    }
}
