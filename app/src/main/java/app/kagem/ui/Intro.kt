package app.kagem.ui

import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.SystemClock
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.viewinterop.AndroidView
import app.kagem.R
import app.kagem.core.Device
import app.kagem.core.Errors
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Straight-lined outlines from the logo's own files: where they stand, and which are white and which violet. */
private class Shape(val x: Float, val y: Float, val width: Float, val height: Float, val white: String, val violet: String)
private val K_EN = Shape(0.0f, 0.0f, 177.0f, 204.0f, "50,196 50,7.5 49.7,5.9 48.7,3.6 47.3,2 45.5,0.8 43,0.1 8,0 4.9,0.6 2.7,2 0.6,4.9 0,8 0.2,197.6 1.1,200 2.7,202 4.5,203.2 7,203.9 42,204 45.1,203.4 47.3,202 48.9,200 50,196.5;105.6,89.2 106.9,90 108.3,90.6 109.9,90.9 111.5,90.8 114,90.1 115.3,89.3 116.5,88.2 175.3,12.9 176.1,11.6 176.7,10.1 177,8.6 176.9,7 176.6,5.5 175.9,4 175,2.7 173.9,1.7 171.6,0.4 169,0 115.7,0 113.1,0.4 111.3,1.3 109.4,3.1 70.8,52.5 69.8,54.4 69.6,55.4 69.4,58 70.2,60.5 71.3,62.3 72.5,63.3;105.6,114.8 106.9,114 108.3,113.4 109.9,113.1 111.5,113.2 114,113.9 115.3,114.7 116.5,115.8 175.3,191.1 176.1,192.4 176.7,193.9 177,195.4 176.9,197 176.6,198.5 175.9,200 175,201.3 173.9,202.3 171.6,203.6 169,204 115.7,204 114.1,203.8 111.7,202.9 110.1,201.7 109.4,200.9 70.8,151.5 69.7,149.1 69.4,147 69.4,146 70.2,143.5 71.3,141.7 72.5,140.7", "67.8,72.4 66.7,71.7 65.5,71.4 64.2,71.4 63,71.7 61.9,72.3 61,73.2 60.4,74.3 60,75.8 60,128.2 60.4,129.7 60.8,130.5 61.4,131.3 62.1,131.9 63.6,132.5 65.1,132.7 66.1,132.5 67,132.2 67.8,131.6 100.9,105.8 101.5,105.1 102.1,104.4 102.5,103.5 102.7,102.3 102.6,101.1 102.3,100.2 101.9,99.4 101.1,98.4")
private val K_AR = Shape(0.0f, 0.0f, 235.7f, 204.0f, "50,8 49.4,4.9 47.7,2.3 45.1,0.6 42,0 7,0.1 4.5,0.8 2,2.7 0.6,4.9 0,8 0,196 0.3,198.1 1.1,200 2.7,202 4.5,203.2 6.4,203.8 42,204 45.1,203.4 47.7,201.7 49.4,199.1 50,196;224.6,12.9 225.7,11.1 226.3,9.1 226.3,7 225.7,5 224.7,3.2 223.6,2 221.9,0.8 219.9,0.2 218.3,0 175.2,0 173.6,0.2 171.7,0.8 169.9,1.9 168.9,3.1 110,78.5 109,80.4 108.6,83 109,85.5 109.4,86.5 110.6,88.3 112.6,89.9 114.5,90.7 116.1,91 160.2,91 161.3,90.8 163.2,90.2 165,89.1 166,87.9;68,204 228.2,204 229.3,203.8 231.3,203.2 233,202 233.7,201.3 234.4,200.4 235.3,198.5 235.7,196.5 235.5,194.4 235.3,193.4 234.3,191.5 166,104.1 164.1,102.3 162.8,101.6 160.8,101.1 116.1,101 114,101.4 112.1,102.4 110.6,103.7 109.4,105.5 108.7,107.5 108.6,109.6 109,111.6 109.7,113.1 137.9,149.3 138.4,150.4 138.4,151.6 137.8,152.8 136.9,153.6 135.4,154 67.5,154 65.9,154.3 64.5,154.8 63.6,155.3 62,156.7 60.6,158.9 60.1,161 60,162 60.1,197 60.6,199.1 62,201.3 63.6,202.7 64.5,203.2 67,203.9", "177.2,92.3 176.3,94 175.9,96 176.1,97.6 177,99.4 222,157 223.7,158.5 226,159.3 227.1,159.3 229.4,158.7 231.2,157.2 232.4,155.2 232.7,153.3 232.7,38.7 232.2,36.4 231.7,35.4 230.7,34.2 228.7,33 227.5,32.8 225.2,32.9 224.1,33.3 222.2,34.7")
private val NAME_EN = Shape(0.0f, 0.0f, 1372.8f, 204.0f, "50,196 50,7.5 49.7,5.9 48.7,3.6 47.3,2 45.5,0.8 43,0.1 8,0 4.9,0.6 2.7,2 0.6,4.9 0,8 0.2,197.6 1.1,200 2.7,202 4.5,203.2 7,203.9 42,204 45.1,203.4 47.3,202 48.9,200 50,196.5;105.6,89.2 106.9,90 108.3,90.6 109.9,90.9 111.5,90.8 114,90.1 115.3,89.3 116.5,88.2 175.3,12.9 176.1,11.6 176.7,10.1 177,8.6 176.9,7 176.6,5.5 175.9,4 175,2.7 173.9,1.7 171.6,0.4 169,0 115.7,0 113.1,0.4 111.3,1.3 109.4,3.1 70.8,52.5 69.8,54.4 69.6,55.4 69.4,58 70.2,60.5 71.3,62.3 72.5,63.3;105.6,114.8 106.9,114 108.3,113.4 109.9,113.1 111.5,113.2 114,113.9 115.3,114.7 116.5,115.8 175.3,191.1 176.1,192.4 176.7,193.9 177,195.4 176.9,197 176.6,198.5 175.9,200 175,201.3 173.9,202.3 171.6,203.6 169,204 115.7,204 114.1,203.8 111.7,202.9 110.1,201.7 109.4,200.9 70.8,151.5 69.7,149.1 69.4,147 69.4,146 70.2,143.5 71.3,141.7 72.5,140.7;188.4,193.5 188.1,197.1 189.4,200.5 192,202.9 195,203.9 236.3,204 239.8,203.2 242.3,201.3 243.8,198.7 276.7,105.5 277.2,102.9 276.7,100.2 254.2,36.7 253.1,35 251.5,33.7 249.1,32.6 247,32.4 244.5,32.8 242.6,33.8 241,35.2 239.7,37.4;369.9,204 373.4,203.2 376.2,200.9 377.7,197.6 377.6,194 315.8,5.5 314.5,3.2 313.1,1.7 310.7,0.4 308.7,0 262.2,0.1 259.2,1.1 256.9,3.2 255.5,6 255.3,9.1 322.1,198.7 323,200.5 324.4,202.1 327.1,203.6 329.1,204;409.9,0 407.3,0.4 404.6,2 402.7,4.5 401.9,7.5 401.9,196 402.7,199.5 403.9,201.3 405.5,202.7 407.3,203.6 409.4,204 509.9,204 512.5,203.6 515.2,202 517.1,199.5 517.9,196.5 517.9,161.5 517.1,158.5 515.2,156 513,154.6 510.4,154 454.7,154 453.1,153.4 452.1,152.1 451.9,52.6 453.1,50.6 454.9,50 561.5,50 564.1,49.6 566,48.6 568.2,46.4 569.3,43.5 569.3,40.4 568.1,37.5 540.9,2.7 538.4,0.8 534.9,0;577.9,108 577.5,105.4 576.8,104 575.9,102.7 574.8,101.7 573.4,100.8 572,100.3 570.4,100 507.4,100 506.3,100.2 504.4,100.8 503.5,101.3 501.9,102.7 501.2,103.6 500.3,105.4 499.9,108 499.9,136 500.2,138.1 501.2,140.4 502.2,141.7 503.5,142.7 504.8,143.4 506.3,143.8 507.9,144 525.3,144 526.7,144.6 527.4,145.3 527.7,146 527.9,147 527.9,196.5 528.3,198.6 529.2,200.4 529.9,201.3 531.5,202.7 532.4,203.2 534.9,203.9 570.4,204 571.5,203.8 573.4,203.2 575.2,202 575.9,201.3 577.3,199.1 577.6,198.1 577.9,196;649.9,196 649.9,7.5 649.6,5.9 648.8,4 647.6,2.3 645.9,1.1 642.9,0.1 607.9,0 604.4,0.8 602.2,2.3 600.7,4.5 599.9,7.5 600.1,197.6 600.7,199.5 602.2,201.7 604.4,203.2 606.3,203.8 641.9,204 645.4,203.2 647.6,201.7 649.1,199.5 649.9,196.5;708.9,0 667.4,0 666.3,0.2 664.8,0.6 663.5,1.3 661.9,2.7 661.2,3.6 660.5,4.9 660.2,5.9 659.9,7.5 659.9,42.5 660.1,43.6 660.3,44.6 660.7,45.5 661.5,46.9 662.2,47.7 663.5,48.7 664.4,49.2 665.8,49.7 666.9,49.9 667.9,50 735.5,50 737.1,49.8 738.1,49.6 739,49.2 740,48.6 740.8,48 741.5,47.3 742.4,46 742.9,45 743.2,44 743.4,43 743.5,42 743.4,40.9 743.2,39.9 742.9,38.9 742.1,37.5 714.9,2.7 714.2,1.9 713.3,1.3 712.4,0.8 711.5,0.4 710,0.1;667.9,81 666.3,81.2 664.8,81.6 663.9,82.1 663,82.7 662.2,83.3 661.2,84.6 660.5,85.9 660.2,86.9 660,88 659.9,89 659.9,115.5 660.1,116.6 660.5,118.1 661.2,119.4 661.9,120.3 662.6,121 663.9,121.9 664.8,122.4 666.3,122.8 667.4,123 713.5,123 714.5,122.9 716.1,122.6 717,122.2 718,121.6 719.2,120.6 719.9,119.8 720.4,119 720.9,118 721.2,117 721.4,116 721.5,114.4 721.3,113.4 720.9,111.9 720.4,110.9 719.8,110.1 699.5,84.1 698.8,83.3 698,82.6 697.1,82.1 696.2,81.6 695.2,81.3 693.7,81;667.9,154 666.9,154.1 665.3,154.4 663.9,155.1 662.6,156 661.5,157.1 660.7,158.5 660.2,159.9 659.9,161.5 659.9,196.5 660.1,197.6 660.3,198.6 660.7,199.5 661.2,200.4 662.2,201.7 663,202.3 663.9,202.9 664.8,203.4 665.8,203.7 666.9,203.9 667.9,204 744,204 745.1,203.8 746.1,203.6 747,203.2 748,202.6 749.2,201.6 749.9,200.8 750.4,200 750.9,199 751.3,197.5 751.5,196.5 751.5,195.4 751.3,194.4 751.1,193.4 750.6,192.4 750.1,191.5 722.9,156.7 722.2,155.9 721.3,155.3 720,154.6 719,154.3 718,154.1 716.9,154", "67.8,72.4 66.7,71.7 65.5,71.4 64.2,71.4 63,71.7 61.9,72.3 61,73.2 60.4,74.3 60,75.8 60,128.2 60.4,129.7 60.8,130.5 61.4,131.3 62.1,131.9 63.6,132.5 65.1,132.7 66.1,132.5 67,132.2 67.8,131.6 100.9,105.8 101.5,105.1 102.1,104.4 102.5,103.5 102.7,102.3 102.6,101.1 102.3,100.2 101.9,99.4 101.1,98.4;865.5,196 865.5,7.5 865.2,5.9 864.4,4 863.2,2.3 861.5,1.1 859.1,0.2 823.5,0 820,0.8 817.8,2.3 816.3,4.5 815.5,7.5 815.6,197.6 816.3,199.5 817.8,201.7 820,203.2 821.9,203.8 857.5,204 861,203.2 863.2,201.7 864.7,199.5 865.5,196.5;883.5,154 882.5,154.1 881.4,154.3 880.4,154.6 879,155.3 877.8,156.3 877.1,157.1 876.3,158.5 875.8,159.9 875.5,161.5 875.6,197 875.8,198.1 876.1,199.1 876.6,200 877.1,200.9 877.8,201.7 879,202.7 880.4,203.4 881.4,203.7 882.5,203.9 883.5,204 943.7,204 944.7,203.8 945.7,203.6 946.7,203.2 947.6,202.6 948.4,202 949.2,201.3 949.8,200.4 950.3,199.5 950.7,198.5 951.1,197 951.2,196 951.1,194.9 950.7,193.4 950.3,192.4 949.8,191.5 922.6,156.7 921.8,155.9 921,155.3 920.1,154.8 919.1,154.4 918.1,154.2 917.1,154;1021.2,8 1020.5,4.9 1018.8,2.3 1016.2,0.6 1013.2,0 978.1,0.1 975.6,0.8 973.5,2.3 972,4.5 971.2,8 971.2,196 971.4,198.1 972.2,200 973.9,202 976.1,203.4 978.1,203.9 1013.2,204 1016.7,203.2 1018.8,201.7 1020.3,199.5 1021.2,196;1201.2,8 1201.1,7 1200.7,5.4 1200.1,4 1199.2,2.7 1198,1.7 1196.7,0.8 1195.2,0.3 1193.7,0 1049.2,0 1047.6,0.2 1046.6,0.4 1045.6,0.8 1044.3,1.7 1043.1,2.7 1042.5,3.6 1041.8,4.9 1041.4,5.9 1041.2,7 1041.2,8 1041.2,42 1041.3,43.6 1041.8,45.1 1042.5,46.4 1043.1,47.3 1043.9,48 1045.2,48.9 1046.1,49.4 1047.1,49.7 1048.6,50 1193.7,50 1194.7,49.8 1195.7,49.6 1196.7,49.2 1198,48.3 1199.2,47.3 1199.8,46.4 1200.3,45.5 1200.7,44.6 1201.1,43 1201.2,42;1146.2,68 1145.5,64.9 1144.5,63.1 1142.6,61.3 1139.7,60.2 1104.2,60 1102.6,60.2 1100.6,60.8 1098.1,62.7 1096.6,65.4 1096.2,68 1096.2,196.5 1096.8,199.1 1097.8,200.9 1099.3,202.3 1100.6,203.2 1103.1,203.9 1138.2,204 1141.2,203.4 1143.8,201.7 1145.3,199.5 1146,197.6 1146.2,196;1271.2,196 1271.1,7.5 1270.9,5.9 1269.8,3.6 1268.4,2 1266.7,0.8 1264.7,0.2 1229.2,0 1225.6,0.8 1223.5,2.3 1221.8,4.9 1221.2,7.5 1221.3,197.6 1222.2,200 1223.5,201.7 1225.6,203.2 1228.1,203.9 1263.2,204 1266.2,203.4 1268.4,202 1270.1,200 1271.1,196.5;1289.2,0 1288.1,0.1 1286.6,0.4 1285.2,1.1 1283.9,2 1282.8,3.1 1282,4.5 1281.4,5.9 1281.2,7.5 1281.2,42.5 1281.3,43.6 1281.8,45.1 1282.2,46 1282.8,46.9 1283.9,48 1284.7,48.7 1285.6,49.2 1286.6,49.6 1288.1,49.9 1289.2,50 1356.8,50 1357.9,49.9 1358.9,49.7 1359.9,49.4 1360.8,48.9 1361.7,48.3 1362.8,47.3 1363.5,46.4 1364,45.5 1364.4,44.5 1364.7,43.5 1364.8,42.5 1364.7,40.9 1364.4,39.4 1364,38.4 1363.4,37.5 1336.6,3.1 1335.9,2.3 1335.1,1.6 1333.8,0.8 1332.3,0.3 1331.3,0.1 1330.3,0;1289.2,81 1287.6,81.2 1286.6,81.4 1285.6,81.8 1284.3,82.7 1283.1,83.7 1282.5,84.6 1281.8,85.9 1281.3,87.4 1281.2,89 1281.2,115.5 1281.3,116.6 1281.8,118.1 1282.2,119 1282.8,119.9 1283.5,120.7 1284.3,121.3 1285.2,121.9 1286.1,122.4 1287.6,122.8 1288.6,123 1334.6,123 1335.6,122.9 1336.6,122.7 1337.6,122.4 1339,121.6 1339.9,121 1340.6,120.3 1341.5,119 1342,118 1342.3,117 1342.5,116 1342.5,114.4 1342.4,113.4 1341.9,111.9 1341.5,110.9 1340.9,110.1 1320.6,84.1 1319.9,83.3 1319.1,82.6 1318.2,82.1 1317.3,81.6 1315.8,81.2 1314.8,81;1338.3,154 1288.6,154 1287.1,154.3 1286.1,154.6 1285.2,155.1 1283.9,156 1283.1,156.7 1282,158.5 1281.4,159.9 1281.2,161.5 1281.2,196.5 1281.3,197.6 1281.6,198.6 1282,199.5 1282.5,200.4 1283.5,201.7 1284.3,202.3 1285.2,202.9 1286.1,203.4 1287.1,203.7 1288.1,203.9 1289.2,204 1365.3,204 1366.4,203.8 1367.4,203.6 1368.4,203.2 1369.7,202.3 1370.5,201.6 1371.2,200.8 1371.8,200 1372.2,199 1372.6,198 1372.8,197 1372.8,196 1372.7,194.4 1372.4,193.4 1372,192.4 1371.4,191.5 1344.2,156.7 1343.5,155.9 1342.2,155.1 1341.3,154.6 1340.3,154.3 1339.3,154.1")
private val NAME_AR = Shape(-908.7f, 0.0f, 1144.4f, 333.0f, "50,8 49.4,4.9 47.7,2.3 45.1,0.6 42,0 7,0.1 4.5,0.8 2,2.7 0.6,4.9 0,8 0,196 0.3,198.1 1.1,200 2.7,202 4.5,203.2 6.4,203.8 42,204 45.1,203.4 47.7,201.7 49.4,199.1 50,196;224.6,12.9 225.7,11.1 226.3,9.1 226.3,7 225.7,5 224.7,3.2 223.6,2 221.9,0.8 219.9,0.2 218.3,0 175.2,0 173.6,0.2 171.7,0.8 169.9,1.9 168.9,3.1 110,78.5 109,80.4 108.6,83 109,85.5 109.4,86.5 110.6,88.3 112.6,89.9 114.5,90.7 116.1,91 160.2,91 161.3,90.8 163.2,90.2 165,89.1 166,87.9;68,204 228.2,204 229.3,203.8 231.3,203.2 233,202 233.7,201.3 234.4,200.4 235.3,198.5 235.7,196.5 235.5,194.4 235.3,193.4 234.3,191.5 166,104.1 164.1,102.3 162.8,101.6 160.8,101.1 116.1,101 114,101.4 112.1,102.4 110.6,103.7 109.4,105.5 108.7,107.5 108.6,109.6 109,111.6 109.7,113.1 137.9,149.3 138.4,150.4 138.4,151.6 137.8,152.8 136.9,153.6 135.4,154 67.5,154 65.9,154.3 64.5,154.8 63.6,155.3 62,156.7 60.6,158.9 60.1,161 60,162 60.1,197 60.6,199.1 62,201.3 63.6,202.7 64.5,203.2 67,203.9;-120.8,149.2 -120.2,150.6 -120.4,152.3 -121.5,153.5 -122.9,154 -229.7,154 -232.8,154.6 -234.6,155.7 -236.1,157.1 -237.1,158.9 -237.7,161.5 -237.7,196 -237.5,198.1 -236.1,200.9 -235,202 -233.3,203.2 -231.8,203.7 -229.7,204 -30.9,204 -29.3,203.8 -27.3,203.2 -24.8,201.3 -23.5,199 -22.9,196.5 -23.2,193.9 -24.6,191.1 -125.4,62.1 -126.8,60.6 -129.1,59.4 -131.7,59 -198.5,59 -201,59.6 -202.8,60.7 -204.3,62.1 -205.1,63.5 -205.9,66.5 -205.9,101.5 -205.7,103.1 -204.9,105 -203.2,107 -201.5,108.2 -198.5,109 -153.6,109 -152.3,109.3 -151.2,110.2;-394.7,272 -394.7,152.5 -395.3,149.9 -396.4,148.1 -397.9,146.7 -399.2,145.8 -401.7,145.1 -436.7,145 -439.8,145.6 -442.4,147.3 -443.9,149.5 -444.7,152.5 -444.7,272.5 -444.1,275.1 -443.1,276.9 -442,278 -440.3,279.2 -437.8,279.9 -402.7,280 -399.7,279.4 -397.5,278 -395.6,275.5 -394.8,273;-297.7,227 -298,228.1 -298.6,229.1 -299.6,229.8 -300.5,230 -376.7,230 -378.8,230.3 -380.7,231.1 -382.4,232.3 -383.7,234 -384.3,235.4 -384.7,237.5 -384.7,272 -384.1,275.1 -382.4,277.7 -379.8,279.4 -376.7,280 -255.7,280 -254.2,279.8 -252.2,279.2 -250.9,278.3 -249.4,276.9 -248.2,274.6 -247.7,272 -247.7,162 -247.9,160.4 -248.6,158.5 -249.7,156.7 -251.3,155.3 -253.2,154.4 -255.2,154 -290.2,154 -292.8,154.6 -295.4,156.3 -296.4,157.6 -297.3,159.4 -297.7,162;-352.7,299 -352.9,297.4 -353.3,295.9 -354.1,294.6 -355.1,293.3 -356.3,292.3 -357.7,291.6 -359.2,291.2 -360.7,291 -386.7,291 -387.8,291.1 -388.8,291.3 -389.8,291.6 -391.2,292.3 -392,293 -393.1,294.1 -393.7,295 -394.3,296.4 -394.6,297.4 -394.7,299 -394.7,325 -394.7,326 -394.3,327.6 -393.9,328.5 -393.4,329.4 -392.7,330.3 -392,331 -390.7,331.9 -389.8,332.4 -388.8,332.7 -387.8,332.9 -386.7,333 -360.7,333 -359.2,332.8 -357.7,332.4 -356.7,331.9 -355.9,331.3 -354.7,330.3 -353.8,329 -353.3,328.1 -352.9,326.6 -352.7,325;-298.7,299 -298.9,297.4 -299.3,295.9 -300.1,294.6 -301.1,293.3 -302.3,292.3 -303.7,291.6 -305.2,291.2 -306.7,291 -332.7,291 -333.8,291.1 -334.8,291.3 -335.8,291.6 -337.2,292.3 -338,293 -339.1,294.1 -339.7,295 -340.3,296.4 -340.6,297.4 -340.7,299 -340.7,325 -340.7,326 -340.3,327.6 -339.9,328.5 -339.4,329.4 -338.7,330.3 -338,331 -336.7,331.9 -335.8,332.4 -334.8,332.7 -333.8,332.9 -332.7,333 -306.7,333 -305.2,332.8 -303.7,332.4 -302.7,331.9 -301.9,331.3 -300.7,330.3 -299.8,329 -299.3,328.1 -298.9,326.6 -298.7,325", "-178.1,220.6 -179.3,220.1 -180.6,219.9 -182,220 -183.2,220.5 -184.2,221.3 -185,222.4 -185.5,223.3 -185.7,224.5 -185.7,267.1 -185.7,267.8 -185.5,268.7 -185,269.6 -184.7,270.2 -184,270.9 -183.5,271.3 -182.6,271.8 -182,272 -181,272.1 -179.7,272 -178.7,271.7 -178.1,271.4 -142.7,249.9 -142.3,249.4 -141.5,248.4 -141,247.1 -140.9,246.2 -141,244.9 -141.5,243.6 -142.3,242.6 -143,241.9;-490.7,196 -490.7,7.5 -491.1,5.4 -492.1,3.6 -493.9,1.7 -496.2,0.4 -498.2,0 -533.8,0.1 -536.3,0.8 -538,2 -539.4,3.6 -540.5,5.9 -540.7,8 -540.7,151 -541.2,152.7 -542.4,153.7 -543.5,154 -583.8,154.1 -586.3,154.8 -588.7,156.7 -590.1,158.9 -590.7,161.5 -590.7,196.5 -590.3,198.6 -589.4,200.4 -588,202 -585.8,203.4 -582.7,204 -498.2,204 -495.2,203.2 -493.5,202 -491.6,199.5 -490.8,197;-600.7,196 -600.9,6.4 -601.8,4 -603.1,2.3 -604.7,1.1 -607.2,0.2 -642.7,0 -645.3,0.4 -648,2 -649.9,4.5 -650.7,7.5 -650.7,196 -650.5,198.1 -649.7,200 -648,202 -646.3,203.2 -643.8,203.9 -608.7,204 -606.2,203.6 -603.5,202 -601.8,200 -600.7,196.5;-672.7,196 -672.7,93.5 -673.3,90.9 -674.4,89.1 -675.9,87.7 -678.2,86.4 -680.7,86 -715.2,86 -716.8,86.3 -718.3,86.8 -719.6,87.7 -721.1,89.1 -722.1,90.9 -722.7,93.5 -722.7,151 -723.2,152.7 -724.1,153.5 -725.5,154 -767.8,154.1 -770.3,154.8 -772.4,156.3 -773.9,158.5 -774.5,159.9 -774.7,161.5 -774.7,197 -774.3,198.6 -773.1,200.9 -771.2,202.7 -769.3,203.6 -766.7,204 -679.7,203.9 -677.2,203.2 -675.9,202.3 -674.7,201.3 -673.3,199.1 -672.7,196.5;-858.7,151 -858.7,93.5 -859.5,90.5 -860.7,88.7 -861.9,87.7 -863.2,86.8 -865.7,86.1 -901.8,86.1 -903.8,86.6 -905.6,87.7 -907.4,89.6 -908.3,91.4 -908.7,94 -908.7,196 -908.5,198.1 -907.9,199.5 -906,202 -903.3,203.6 -900.7,204 -792.7,204 -790.2,203.6 -788.3,202.7 -786.7,201.3 -785.3,199.1 -784.8,197 -784.7,161.5 -785.3,158.9 -786.7,156.7 -789.2,154.8 -791.7,154.1 -855.9,154 -857.2,153.6 -857.8,153.1 -858.7,151.4;-725.7,224 -725.9,222.4 -726.3,220.9 -727.1,219.6 -728.1,218.3 -729.3,217.3 -730.7,216.6 -732.2,216.2 -733.7,216 -759.7,216 -760.8,216.1 -761.8,216.3 -762.8,216.6 -764.2,217.3 -765,218 -766.1,219.1 -766.7,220 -767.3,221.4 -767.6,222.4 -767.7,224 -767.7,250 -767.7,251 -767.3,252.6 -766.9,253.5 -766.4,254.4 -765.7,255.3 -765,256 -763.7,256.9 -762.8,257.4 -761.8,257.7 -760.8,257.9 -759.7,258 -733.7,258 -732.2,257.8 -730.7,257.4 -729.7,256.9 -728.9,256.3 -727.7,255.3 -726.8,254 -726.3,253.1 -725.9,251.6 -725.7,250;-671.7,224 -671.9,222.4 -672.3,220.9 -673.1,219.6 -674.1,218.3 -675.3,217.3 -676.7,216.6 -678.2,216.2 -679.7,216 -705.7,216 -706.8,216.1 -707.8,216.3 -708.8,216.6 -710.2,217.3 -711,218 -712.1,219.1 -712.7,220 -713.3,221.4 -713.6,222.4 -713.7,224 -713.7,250 -713.7,251 -713.3,252.6 -712.9,253.5 -712.4,254.4 -711.7,255.3 -711,256 -709.7,256.9 -708.8,257.4 -707.8,257.7 -706.8,257.9 -705.7,258 -679.7,258 -678.2,257.8 -676.7,257.4 -675.7,256.9 -674.9,256.3 -673.7,255.3 -672.8,254 -672.3,253.1 -671.9,251.6 -671.7,250;-796.7,51 -796.9,49.4 -797.3,47.9 -798.1,46.6 -799.1,45.3 -800.3,44.3 -801.7,43.6 -803.2,43.2 -804.7,43 -830.7,43 -831.8,43.1 -832.8,43.3 -833.8,43.6 -835.2,44.3 -836,45 -837.1,46.1 -837.7,47 -838.3,48.4 -838.6,49.4 -838.7,51 -838.7,77 -838.7,78 -838.3,79.6 -837.9,80.5 -837.4,81.4 -836.7,82.3 -836,83 -834.7,83.9 -833.8,84.4 -832.8,84.7 -831.8,84.9 -830.7,85 -804.7,85 -803.2,84.8 -801.7,84.4 -800.7,83.9 -799.9,83.3 -798.7,82.3 -797.8,81 -797.3,80.1 -796.9,78.6 -796.7,77;-742.7,51 -742.9,49.4 -743.3,47.9 -744.1,46.6 -745.1,45.3 -746.3,44.3 -747.7,43.6 -749.2,43.2 -750.7,43 -776.7,43 -777.8,43.1 -778.8,43.3 -779.8,43.6 -781.2,44.3 -782,45 -783.1,46.1 -783.7,47 -784.3,48.4 -784.6,49.4 -784.7,51 -784.7,77 -784.7,78 -784.3,79.6 -783.9,80.5 -783.4,81.4 -782.7,82.3 -782,83 -780.7,83.9 -779.8,84.4 -778.8,84.7 -777.8,84.9 -776.7,85 -750.7,85 -749.2,84.8 -747.7,84.4 -746.7,83.9 -745.9,83.3 -744.7,82.3 -743.8,81 -743.3,80.1 -742.9,78.6 -742.7,77")

/**
 * The opening of Kage Lite, the same as Kage 4's, drawn by the device itself from the lines of the logo: no film is kept or played. A light finds
 * the letter in the dark, the play triangle opens, one goes through it, and the name comes out. It always lasts the same; the app gets ready behind it.
 */
internal class Film(arabic: Boolean) {
  /** A closed line of points around the letter's middle, one unit being the letter's height. */
  private class Line(val x: FloatArray, val y: FloatArray)

  private val rtl = arabic
  private val whites: List<Line>
  private val play: Line
  private val aimX: Float
  private val aimY: Float
  private val word = Path()
  private val wordPlay = Path()
  private val wordWidth: Float
  private val path = Path()
  private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
  private val place = Matrix()
  private val put = Path()

  init {
    val mark = if (arabic) K_AR else K_EN
    val mx = mark.x + mark.width / 2
    val my = mark.y + mark.height / 2
    fun lines(d: String) = points(d).map { l -> Line(FloatArray(l.size) { (l[it].first - mx) / mark.height }, FloatArray(l.size) { (l[it].second - my) / mark.height }) }
    whites = lines(mark.white)
    play = lines(mark.violet).first()
    aimX = play.x.average().toFloat()
    aimY = play.y.average().toFloat()
    val name = if (arabic) NAME_AR else NAME_EN
    wordWidth = name.width
    fun fill(to: Path, d: String) = points(d).forEach { l ->
      l.forEachIndexed { i, (x, y) -> val a = x - name.x - name.width / 2; val b = y - name.y - name.height / 2; if (i == 0) to.moveTo(a, b) else to.lineTo(a, b) }
      to.close()
    }
    fill(word, name.white)
    fill(wordPlay, name.violet)
  }

  // the eye: how far, what it looks at, how the letter is turned
  private var far = 0f
  private var lookX = 0f
  private var lookY = 0f
  private var turnCos = 1f
  private var turnSin = 0f
  /** How much nearer the eye comes while one picture of the film stands: what is close is drawn smeared by it. */
  private var rush = 0f
  private var w = 0f
  private var h = 0f

  private fun eye(t: Float) {
    distance(t + .007f)
    rush = far
    distance(t - .007f)
    rush -= far
    distance(t)
    val aim = soft(part(t, GO - .15f, .75f))
    lookX = aimX * aim
    lookY = aimY * aim
    val turn = (if (rtl) -1 else 1) * (.40f * (1 - slow(part(t, .25f, 1.9f))) + .17f * (1 - soft(part(t, GO - .12f, .55f))))
    turnCos = cos(turn)
    turnSin = sin(turn)
  }

  private fun distance(t: Float) {
    val rest = LENS / (if (h > w) .44f * w / h * 1.15f else .44f)
    val near = rest * (1 - .10f * soft(part(t, .2f, 2f)))
    val k = part(t, GO, THROUGH - GO)
    far = if (k > 0) near * (1 - soft(min(1f, k * 1.2f))) - (DEEP + .1f) * max(0f, (k - .40f) / .60f).pow(1.45f) else near
  }

  /** Fills [l] at the depth [z] with the ink; in the rush its edge spreads over the way it makes meanwhile. */
  private fun smeared(c: Canvas, l: Line, z: Float, fine: Boolean, face: Boolean = false) {
    val way = -rush * LENS / max(z + far, .05f)
    if (!fine || way < .02f) {
      if (see(l, z) >= .03f) c.drawPath(path, ink)
      return
    }
    // what one goes through: the nearest and widest first, faintly; what flies by at the side, the other way round
    for (i in 0 until SMEAR) {
      if (see(l, z + rush * (.5f - i / (SMEAR - 1f)) * (if (face) -1 else 1)) < .03f) continue
      ink.alpha = 255 / (SMEAR - i)
      c.drawPath(path, ink)
    }
    ink.alpha = 255
  }

  /** Puts [l], standing [z] behind the letter's face, into [path] as the eye sees it, and says how near its nearest point is. */
  private fun see(l: Line, z: Float): Float {
    path.rewind()
    var least = Float.MAX_VALUE
    for (i in l.x.indices) {
      val a = l.x[i] * turnCos + z * turnSin
      val b = -l.x[i] * turnSin + z * turnCos + far
      if (b < least) least = b
      val s = LENS / max(b, .02f) * h
      val x = w / 2 + (a - lookX) * s
      val y = h / 2 + (l.y[i] - lookY) * s
      // further than this is only outside the screen
      val e = 20 * h
      if (i == 0) path.moveTo(x.coerceIn(-e, e), y.coerceIn(-e, e)) else path.lineTo(x.coerceIn(-e, e), y.coerceIn(-e, e))
    }
    path.close()
    return least
  }

  private fun violet(k: Float, white: Float = 0f) =
    rgb((.561f * (1 - white) + white) * k, (.482f * (1 - white) + white) * k, (1f * (1 - white) + white) * k)

  private fun rgb(r: Float, g: Float, b: Float): Int =
    Color.rgb((r.coerceIn(0f, 1f) * 255).toInt(), (g.coerceIn(0f, 1f) * 255).toInt(), (b.coerceIn(0f, 1f) * 255).toInt())

  /** One picture of it, [t] seconds from its beginning. [slices]: how finely the letter's depth is drawn. */
  fun draw(c: Canvas, t: Float, slices: Int = 28) {
    w = c.width.toFloat()
    h = c.height.toFloat()
    ink.shader = null
    ink.alpha = 255
    if (t < THROUGH + .02f) letter(c, t, slices) else name(c, t)
  }

  private fun letter(c: Canvas, t: Float, slices: Int) {
    val fine = slices > 12
    c.drawColor(Color.BLACK)
    eye(t)
    val lit = soft(part(t, .35f, .75f))
    val on = slow(part(t, LIGHT, .22f))
    // the light it throws around itself
    val glow = .10f * lit + .26f * on * (1 - part(t, GO + .3f, .4f))
    if (glow > .005f && far > .3f) {
      val r = LENS / far * h * .95f
      ink.shader =
        RadialGradient(
          w / 2,
          h / 2,
          max(r, 1f),
          intArrayOf(Color.argb((glow * 150).toInt(), 150, 130, 255), Color.argb((glow * 60).toInt(), 120, 100, 230), 0),
          floatArrayOf(0f, .5f, 1f),
          Shader.TileMode.CLAMP,
        )
      c.drawRect(0f, 0f, w, h, ink)
      ink.shader = null
    }
    if (on > 0) tunnel(c, on, fine)
    // the letter's depth, the far slices first
    val dim = 1 - .35f * on
    if (lit > 0)
      for (i in slices downTo 1) {
        val q = i / slices.toFloat()
        val k = (.20f + .80f * (1 - q).pow(1.4f)) * lit * dim
        ink.color = rgb(.23f * k, .17f * k, .62f * k)
        for (l in whites) if (see(l, THICK * q) >= .03f) c.drawPath(path, ink)
      }
    // its face, and the light that goes over it along the letter's own slope
    val s = LENS / max(far, .05f) * h
    if (s < h * 60 && far > .03f) {
      val b = -.9f + 2.6f * part(t, .30f, .85f)
      val dx = (if (rtl) -1 else 1) * sin(SLOPE)
      val dy = cos(SLOPE)
      ink.shader =
        LinearGradient(
          w / 2 + dx * s * (b - 1),
          h / 2 + dy * s * (b - 1),
          w / 2 + dx * s * (b + .12f),
          h / 2 + dy * s * (b + .12f),
          intArrayOf(rgb(.98f, .97f, 1f), Color.WHITE, Color.WHITE, rgb(.012f, .010f, .025f)),
          floatArrayOf(0f, .80f, .90f, 1f),
          Shader.TileMode.CLAMP,
        )
      for (l in whites) smeared(c, l, 0f, fine, true)
      // the light its edge throws on the dark
      if (on > 0 && s < h * 4) {
        ink.style = Paint.Style.STROKE; ink.strokeJoin = Paint.Join.ROUND
        for (i in 1..HALO) { ink.strokeWidth = s * .035f * i; ink.alpha = (on * 11).toInt(); for (l in whites) if (see(l, 0f) >= .03f) c.drawPath(path, ink) }
        ink.style = Paint.Style.FILL; ink.alpha = 255
      }
      ink.shader = null
    }
    // the triangle is a face of the letter until it lights up and opens
    val open = 1 - slow(part(t, GO - .02f, .45f))
    if (open > 0 && see(play, 0f) > .03f) {
      ink.color = violet((.10f + .90f * lit) * (1 - on) + on, .45f * on)
      ink.alpha = (open * (if (t < LIGHT) lit else 1f) * 255).toInt()
      c.drawPath(path, ink)
      ink.alpha = 255
    }
  }

  /** Triangles inside triangles, seen through the first one, and the violet at their end. */
  private fun tunnel(c: Canvas, on: Float, fine: Boolean) {
    c.save()
    if (see(play, 0f) > .03f) {
      put.set(path)
      c.clipPath(put)
    }
    c.drawColor(violet(.10f * on))
    for (n in 0 until 10) {
      val z = .22f + n * .82f
      for (rim in 0..1) {
        val at = if (rim == 0) z else z + .17f
        val d = see(play, at)
        if (d <= .05f) continue
        val fog = exp(-.13f * max(0f, d))
        val third = n % 3 == 0
        ink.color =
          if (rim == 0) violet((if (third) 1.35f else 1.3f) * fog * min(1f, d / .7f) * on, if (third) .55f else 0f)
          else violet(.10f * fog * on)
        smeared(c, play, at, fine)
      }
    }
    if (see(play, DEEP) > .02f) {
      ink.color = violet(on)
      smeared(c, play, DEEP, fine)
    } else c.drawColor(violet(1f))
    c.restore()
  }

  private fun name(c: Canvas, t: Float) {
    val from = THROUGH + .02f
    c.drawColor(violet(1 - soft(part(t, from, .80f)), .06f))
    val seen = soft(part(t, from, .22f)) * (1 - soft(part(t, LONG - .55f, .45f)))
    if (seen <= 0) return
    val width = w * (if (h > w) .70f else .44f)
    val z = 1.16f - .16f * slow(part(t, from, .9f)) + .02f * (t - THROUGH)
    val glow = part(t, THROUGH + .4f, .6f) * seen
    if (glow > 0) {
      ink.shader =
        RadialGradient(
          w / 2,
          h / 2,
          width * .75f,
          intArrayOf(Color.argb((glow * 26).toInt(), 200, 190, 255), 0),
          null,
          Shader.TileMode.CLAMP,
        )
      c.save()
      c.scale(1f, .5f, w / 2, h / 2)
      c.drawRect(0f, -h, w, 2 * h, ink)
      c.restore()
      ink.shader = null
    }
    val s = width / wordWidth * z
    place.setScale(s, s)
    place.postTranslate(w / 2, h / 2)
    word.transform(place, put)
    ink.color = Color.WHITE
    ink.alpha = (seen * 255).toInt()
    c.drawPath(put, ink)
    wordPlay.transform(place, put)
    ink.color = violet(1f)
    ink.alpha = (seen * 255).toInt()
    c.drawPath(put, ink)
    ink.alpha = 255
  }

  companion object {
    /** Seconds, whatever the app has ready by then. */
    const val LONG = 5.5f
    private const val LENS = 2f
    private const val THICK = .34f
    private const val DEEP = 8.4f
    private const val LIGHT = 2f
    private const val GO = 2.15f
    private const val THROUGH = 3.35f
    private const val HALO = 5
    private const val SMEAR = 9
    private const val SLOPE = .9076f

    private fun part(t: Float, from: Float, long: Float) = ((t - from) / long).coerceIn(0f, 1f)

    private fun slow(x: Float) = 1 - (1 - x).pow(3)

    private fun soft(x: Float) = x * x * (3 - 2 * x)

    /** The outlines of a shape: points apart by a space, lines by a semicolon. */
    private fun points(d: String) = d.split(';').map { l -> l.split(' ').map { p -> p.split(',').let { it[0].toFloat() to it[1].toFloat() } } }
  }
}

/** How long a screen may take to give the film its place. The clock of the tests runs far ahead, so they give it more. */
internal var patience = 8000L
/** Draws the film on a thread and a surface of its own: the pages that get ready under it may keep the app's thread busy, and it does not stop for them. */
private class FilmView(c: Context, private val arabic: Boolean, private val sound: Boolean, private val done: () -> Unit) : SurfaceView(c), SurfaceHolder.Callback {
  @Volatile private var running = false
  @Volatile private var began = 0L
  private var player: MediaPlayer? = null
  init { setZOrderOnTop(true); holder.addCallback(this); postDelayed({ if (began == 0L) done() }, patience) } // Nothing can cut it, so a screen that never gives it a place must not stay dark.

  /** Someone's music goes on, and a phone put on silent stays silent. */
  private fun load(): MediaPlayer? {
    val a = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    if (a.isMusicActive || !Device.tv && a.ringerMode != AudioManager.RINGER_MODE_NORMAL) return null
    return MediaPlayer.create(context, R.raw.intro, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build(), a.generateAudioSessionId())
  }

  override fun surfaceCreated(h: SurfaceHolder) {
    // A television draws it smaller and its own chip makes it large: the same to the eye, and half the work.
    if (Device.tv && height > 720) h.setFixedSize(width * 720 / height, 720)
    if (running) return
    running = true; Thread({ run(h) }, "intro").start()
  }

  private fun run(h: SurfaceHolder) {
    val film = Film(arabic); val p = if (sound) runCatching { load() }.getOrNull() else null
    synchronized(this) { if (running) player = p else runCatching { p?.release() } }
    var slices = if (Device.tv) 18 else 28; var slow = 0
    while (running) {
      val now = SystemClock.uptimeMillis()
      if (began == 0L) { began = now; postDelayed({ done() }, (Film.LONG * 1000).toLong() + 2000); synchronized(this) { runCatching { player?.start() } } }
      val t = (now - began) / 1000f
      if (t >= Film.LONG) break
      val c = runCatching { if (Build.VERSION.SDK_INT >= 26) h.lockHardwareCanvas() else h.lockCanvas() }.getOrNull()
      if (c == null) { Thread.sleep(8); continue }
      runCatching { film.draw(c, t, slices) }.onFailure { Errors.note("intro", it); slow = -1 }
      runCatching { h.unlockCanvasAndPost(c) }
      if (slow < 0) break
      // The page under it is drawn by the same drawing thread of Android: where a frame is this slow, the page gets its turn between two of them.
      val spent = SystemClock.uptimeMillis() - now; if (spent > 40) Thread.sleep((spent / 2).coerceAtMost(200))
      // A processor that cannot keep up draws the letter's depth in fewer slices; the film itself never gets longer.
      if (slices > 12) { slow = if (spent > 30) slow + 1 else 0; if (slow > 4) slices = 12 }
    }
    if (running) post { done() }
    running = false
  }
  override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) {}
  override fun surfaceDestroyed(h: SurfaceHolder) = stop()
  fun stop() { running = false; synchronized(this) { runCatching { player?.release() }; player = null } }
}

/** Over everything until the film ends; then the dark under it lifts from the page that got ready meanwhile. Nothing cuts it: it is a part of the app. */
@Composable internal fun Intro(on: Boolean, sound: Boolean, end: () -> Unit) {
  var here by remember { mutableStateOf(on) }
  val dark = animateFloatAsState(if (on) 1f else 0f, tween(280), label = "intro") { here = false }
  if (!here) return
  // The Back gesture does not come as a button, and a page made ready under the film may ask for it later than the film did: this one goes before all.
  if (on && Build.VERSION.SDK_INT >= 33) { val a = LocalContext.current as? android.app.Activity; DisposableEffect(a) { val f = android.window.OnBackInvokedCallback {}; a?.onBackInvokedDispatcher?.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, f); onDispose { a?.onBackInvokedDispatcher?.unregisterOnBackInvokedCallback(f) } } }
  Box(Modifier.fillMaxSize().graphicsLayer { alpha = dark.value }.background(androidx.compose.ui.graphics.Color.Black).pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }) {
    if (on) AndroidView({ FilmView(it, L.code == "ar", sound, end) }, Modifier.fillMaxSize(), onRelease = { it.stop() })
  }
}
