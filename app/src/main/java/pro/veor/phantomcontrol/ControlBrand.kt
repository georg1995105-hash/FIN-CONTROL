package pro.veor.phantomcontrol

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Fixed vector marks from the supplied navigation and actions, with no bitmap dependency. */
internal object ControlIcons {
    private fun outline(name:String,draw:PathBuilder.()->Unit)=ImageVector.Builder(
        name=name,defaultWidth=24.dp,defaultHeight=24.dp,viewportWidth=24f,viewportHeight=24f
    ).apply {
        path(fill=null,stroke=SolidColor(Color.Black),strokeLineWidth=1.7f,
            strokeLineCap=StrokeCap.Round,strokeLineJoin=StrokeJoin.Round) { draw() }
    }.build()
    val Home:ImageVector=outline("ControlHome") {
        moveTo(3f,11f);lineTo(12f,3f);lineTo(21f,11f);lineTo(21f,21f)
        lineTo(15f,21f);lineTo(15f,14f);lineTo(9f,14f);lineTo(9f,21f);lineTo(3f,21f);close()
    }
    val Chat:ImageVector=outline("ControlChat") {
        moveTo(21f,11.5f);curveTo(21f,16.2f,17f,20f,12f,20f)
        curveTo(10.6f,20f,9.2f,19.7f,8f,19.1f);lineTo(3f,21f);lineTo(4.5f,16.5f)
        curveTo(3.5f,15.1f,3f,13.4f,3f,11.5f);curveTo(3f,6.8f,7f,3f,12f,3f)
        curveTo(17f,3f,21f,6.8f,21f,11.5f);close()
    }
    val Code:ImageVector=outline("ControlCode") {
        moveTo(8f,6f);lineTo(2f,12f);lineTo(8f,18f)
        moveTo(16f,6f);lineTo(22f,12f);lineTo(16f,18f)
        moveTo(14f,3f);lineTo(10f,21f)
    }
    val Pulse:ImageVector=outline("ControlPulse") {
        moveTo(2f,12f);lineTo(7f,12f);lineTo(10f,4f);lineTo(14f,20f);lineTo(17f,12f);lineTo(22f,12f)
    }
    val Layers:ImageVector=outline("ControlLayers") {
        moveTo(12f,3f);lineTo(2f,8f);lineTo(12f,13f);lineTo(22f,8f);close()
        moveTo(2f,12f);lineTo(12f,17f);lineTo(22f,12f)
        moveTo(2f,16f);lineTo(12f,21f);lineTo(22f,16f)
    }
    val Store:ImageVector=outline("ControlStore") {
        moveTo(3f,9f);lineTo(5f,3f);lineTo(19f,3f);lineTo(21f,9f);close()
        moveTo(4f,9f);lineTo(4f,21f);lineTo(20f,21f);lineTo(20f,9f)
        moveTo(8f,21f);lineTo(8f,14f);lineTo(13f,14f);lineTo(13f,21f)
        moveTo(3f,12f);lineTo(21f,12f)
    }
    val Database:ImageVector=outline("ControlDatabase") {
        moveTo(21f,6f);curveTo(21f,8.2f,17f,10f,12f,10f)
        curveTo(7f,10f,3f,8.2f,3f,6f);curveTo(3f,3.8f,7f,2f,12f,2f)
        curveTo(17f,2f,21f,3.8f,21f,6f);lineTo(21f,18f)
        curveTo(21f,20.2f,17f,22f,12f,22f);curveTo(7f,22f,3f,20.2f,3f,18f);lineTo(3f,6f)
        moveTo(3f,12f);curveTo(3f,14.2f,7f,16f,12f,16f);curveTo(17f,16f,21f,14.2f,21f,12f)
    }
}

@Composable internal fun ControlBrandHeader(state:ControlState) {
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min=64.dp).padding(horizontal=16.dp,vertical=8.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            Surface(shape=RoundedCornerShape(10.dp),
                border=BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant),
                color=MaterialTheme.colorScheme.background) {
                Box(Modifier.sizeIn(minWidth=36.dp,minHeight=36.dp).padding(6.dp),contentAlignment=Alignment.Center) {
                    Text("P.",fontWeight=FontWeight.Bold,style=MaterialTheme.typography.titleLarge)
                }
            }
            Text(buildAnnotatedString {
                withStyle(SpanStyle(fontWeight=FontWeight.Bold)) { append("PHANTOM ") }
                withStyle(SpanStyle(color=MaterialTheme.colorScheme.onSurfaceVariant)) { append("CONTROL") }
            },Modifier.weight(1f),style=MaterialTheme.typography.titleSmall,letterSpacing=1.sp,
                maxLines=1,overflow=TextOverflow.Ellipsis)
            IconButton(onClick=state::refresh,enabled=!state.busy && !state.refreshing && state.connected) {
                Icon(Icons.Filled.Refresh,"Обновить")
            }
        }
        HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
    }
}
