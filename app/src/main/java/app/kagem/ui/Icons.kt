package app.kagem.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** The app's own line icons, on a 24 grid. */
object Ic {
  private fun line(d: String, fill: Boolean = false, flip: Boolean = false) = lazy {
    ImageVector.Builder("i", 24.dp, 24.dp, 24f, 24f, autoMirror = flip).addPath(PathParser().parsePathString(d).toNodes(), fill = if (fill) SolidColor(Color.White) else null,
      stroke = SolidColor(Color.White), strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round).build()
  }
  val home by line("M4,11L12,4L20,11V20H14V14H10V20H4Z")
  val search by line("M10.5,4A6.5,6.5 0 1 0 10.5,17A6.5,6.5 0 1 0 10.5,4M15.5,15.5L20,20")
  val shelf by line("M5,4V20M10,4V20M14.5,5L19,19.5")
  val gear by line("M4,7H13M17,7H20M4,17H7M11,17H20M15,5V9M9,15V19")
  val parts by line("M4,4H10V10H4ZM14,4H20V10H14ZM4,14H10V20H4ZM17,14V20M14,17H20")
  val play by line("M7,5L18,12L7,19Z", true)
  val pause by line("M8,5V19M16,5V19")
  val heart by line("M12,19.5L5,12.5A4.2,4.2 0 0 1 12,7.5A4.2,4.2 0 0 1 19,12.5Z")
  val heartOn by line("M12,19.5L5,12.5A4.2,4.2 0 0 1 12,7.5A4.2,4.2 0 0 1 19,12.5Z", true)
  val swap by line("M4,8H18M15,5L18,8L15,11M20,16H6M9,13L6,16L9,19")
  val go by line("M9,6L15,12L9,18", flip = true)
  val down by line("M6,9L12,15L18,9")
  val back by line("M19,12H5M11,6L5,12L11,18", flip = true)
  val plus by line("M12,5V19M5,12H19")
  val close by line("M6,6L18,18M18,6L6,18")
  val check by line("M5,12.5L10,17.5L19,7")
  val cc by line("M4,6H20V18H4ZM10.5,10.5A2,2 0 1 0 10.5,13.5M16.5,10.5A2,2 0 1 0 16.5,13.5")
  val next by line("M6,5L15,12L6,19ZM18.5,5V19")
  val list by line("M9,6H20M9,12H20M9,18H20M4.5,6H4.6M4.5,12H4.6M4.5,18H4.6")
  val dots by line("M5,12H5.1M12,12H12.1M19,12H19.1")
  val full by line("M4,9V4H9M15,4H20V9M20,15V20H15M9,20H4V15")
  val rew by line("M12,6L6,12L12,18M19,6L13,12L19,18")
  val fwd by line("M12,6L18,12L12,18M5,6L11,12L5,18")
  val tv by line("M4,8H20V19H4ZM8,4L12,8L16,4")
  val plane by line("M3.5,11.5L20.5,4.5L17,19.5L11,15L20.5,4.5M11,15V20L13.5,17")
  val exit by line("M10,4H5V20H10M9,12H20M16,8L20,12L16,16", flip = true)
}
