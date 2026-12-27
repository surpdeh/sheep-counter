package io.github.surpdeh.sheepcounter.capture

import android.graphics.Matrix
import android.graphics.RectF
import android.util.Size
import io.github.surpdeh.sheepcounter.counting.BoundingBox

/**
 * Moves a box from fractions of a [frame] to fractions of a [view], by way of the sensor that both show.
 * Null when it is wholly outside the view.
 */
internal fun BoundingBox.moved(frame: Size, sensorToFrame: Matrix, view: Size, sensorToView: Matrix): BoundingBox? {
    val frameToView = Matrix()
    if (!sensorToFrame.invert(frameToView)) return null
    frameToView.postConcat(sensorToView)
    val area = RectF(left * frame.width, top * frame.height, right * frame.width, bottom * frame.height)
    frameToView.mapRect(area)
    if (!area.intersects(0f, 0f, view.width.toFloat(), view.height.toFloat())) return null
    return BoundingBox(area.left / view.width, area.top / view.height, area.right / view.width, area.bottom / view.height)
}
