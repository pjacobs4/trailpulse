package dev.trailpulse.phone

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.*
import dev.trailpulse.core.*
import kotlin.math.max

private val seriesColors=listOf(0xff76cef0,0xffbba0ff,0xffffbe60,0xff8ff0b0,0xffff879e,0xffe4e672,0xfff3a3ff).map { Color(it) }

/** Multiple quantities share time, with explicit per-series scales and a selectable labeled y-axis. */
@Composable fun CombinedTelemetryPlot(samples: List<Sample>,cursor: Sample?,units: Units,
    selected: Set<RouteMetric>,onSelect: (Set<RouteMetric>)->Unit) {
    var viewport by remember(samples.firstOrNull()?.at) { mutableStateOf(PlotViewport()) }
    var chartLeft by remember { mutableFloatStateOf(1f) }; var chartTop by remember { mutableFloatStateOf(1f) }
    var chartWidth by remember { mutableFloatStateOf(1f) }; var chartHeight by remember { mutableFloatStateOf(1f) }
    var axisMetric by remember { mutableStateOf(RouteMetric.SPEED) }
    val shown=RouteMetric.entries.filter { it in selected }
    val primary=axisMetric.takeIf { it in shown } ?: shown.firstOrNull()
    val axes=remember(samples,units,shown) { shown.associateWith { m -> plotAxis(m,samples.mapNotNull { units.routeValue(m,it) }) } }
    val first=samples.firstOrNull()?.elapsedMs?:0
    val span=((samples.lastOrNull()?.elapsedMs?:0)-first).coerceAtLeast(1)
    Text("Telemetry",style=MaterialTheme.typography.titleMedium)
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        RouteMetric.entries.forEachIndexed { index,m -> FilterChip(selected=m in selected,
            onClick={ onSelect(if(m in selected) selected-m else selected+m) },
            label={ Text(m.label,color=seriesColors[index%seriesColors.size]) }) }
    }
    if(primary==null) { Text("Choose signals to show together.",style=MaterialTheme.typography.bodySmall); return }
    Text("Each line uses its own scale below. Tap a signal below to label the left axis.",style=MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick={ viewport=viewport.transform(1.5) },modifier=Modifier.semantics { contentDescription="Zoom plot in" }) { Text("+") }
        OutlinedButton(onClick={ viewport=viewport.transform(1/1.5) },enabled=viewport.zoomed,modifier=Modifier.semantics { contentDescription="Zoom plot out" }) { Text("−") }
        TextButton(onClick={ viewport=PlotViewport() }) { Text("Reset axes") }
    }
    Text("Pinch to zoom both axes; drag to pan when zoomed. Scroll outside the plot to move the page.",style=MaterialTheme.typography.bodySmall)
    val axis=axes.getValue(primary)
    Canvas(Modifier.fillMaxWidth().height(230.dp).semantics {
        contentDescription="Telemetry plot"
        stateDescription="Time ${duration(first+(span*viewport.xMin).toLong())} to ${duration(first+(span*viewport.xMax).toLong())}; " +
            "${primary.label} ${"%.1f".format(axis.min+(axis.max-axis.min)*viewport.yMin)} to ${"%.1f".format(axis.min+(axis.max-axis.min)*viewport.yMax)} ${units.routeUnit(primary)}"
    }.pointerInput(Unit) {
        awaitEachGesture {
            val down=awaitFirstDown(requireUnconsumed=false,pass=PointerEventPass.Initial)
            down.consume()
            do {
                val event=awaitPointerEvent(PointerEventPass.Initial)
                if(event.changes.count { it.pressed }>=2 || viewport.zoomed) {
                    val anchor=event.calculateCentroid(useCurrent=false)
                    val pan=event.calculatePan()
                    if(anchor!=Offset.Unspecified) viewport=viewport.transform(event.calculateZoom().toDouble(),
                        ((anchor.x-chartLeft)/chartWidth).toDouble(),(1-(anchor.y-chartTop)/chartHeight).toDouble(),
                        (pan.x/chartWidth).toDouble(),(-pan.y/chartHeight).toDouble())
                }
                event.changes.forEach { it.consume() }
            } while(event.changes.any { it.pressed })
        }
    }) {
        val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=android.graphics.Color.LTGRAY; textSize=11.sp.toPx() }
        val ticks=(0..4).map { fraction -> axis.min+(axis.max-axis.min)*(viewport.yMin+(viewport.yMax-viewport.yMin)*fraction/4) }
        val labels=ticks.map { if(primary==RouteMetric.MODE && it%1.0==0.0) axis.label(it,primary) else "%.1f".format(it) }
        val left=max(52.dp.toPx(),labels.maxOf { paint.measureText(it) }+10.dp.toPx())
        val right=(size.width-4.dp.toPx()).coerceAtLeast(left+1)
        val top=16.dp.toPx(); val bottom=size.height-26.dp.toPx()
        chartLeft=left; chartTop=top; chartWidth=right-left; chartHeight=bottom-top
        fun x(s: Sample)=left+(((s.elapsedMs-first).toDouble()/span-viewport.xMin)/(viewport.xMax-viewport.xMin)).toFloat()*(right-left)
        fun y(v: Double,a: PlotAxis)=bottom-(((v-a.min)/(a.max-a.min)-viewport.yMin)/(viewport.yMax-viewport.yMin)).toFloat()*(bottom-top)
        ticks.forEachIndexed { i,t ->
            val yy=y(t,axis)
            drawLine(Color(0xff34434e),Offset(left,yy),Offset(right,yy),1.dp.toPx())
            paint.textAlign=Paint.Align.RIGHT
            drawContext.canvas.nativeCanvas.drawText(labels[i],left-7.dp.toPx(),yy-(paint.ascent()+paint.descent())/2,paint)
        }
        drawLine(Color.Gray,Offset(left,top),Offset(left,bottom),1.dp.toPx())
        paint.textAlign=Paint.Align.LEFT; drawContext.canvas.nativeCanvas.drawText(duration(first+(span*viewport.xMin).toLong()),left,size.height-3.dp.toPx(),paint)
        paint.textAlign=Paint.Align.RIGHT; drawContext.canvas.nativeCanvas.drawText(duration(first+(span*viewport.xMax).toLong()),right,size.height-3.dp.toPx(),paint)
        clipRect(left,top,right,bottom) {
        shown.forEach { m ->
            val a=axes.getValue(m); val color=seriesColors[m.ordinal%seriesColors.size]
            samples.zipWithNext().forEach { (p,q) ->
                val pv=units.routeValue(m,p); val qv=units.routeValue(m,q)
                if(pv!=null && qv!=null && p.segment==q.segment && q.at-p.at in 0..15000) {
                    if(m in setOf(RouteMetric.MODE,RouteMetric.GEAR)) {
                        drawLine(color,Offset(x(p),y(pv,a)),Offset(x(q),y(pv,a)),2.dp.toPx())
                        drawLine(color,Offset(x(q),y(pv,a)),Offset(x(q),y(qv,a)),2.dp.toPx())
                    } else drawLine(color,Offset(x(p),y(pv,a)),Offset(x(q),y(qv,a)),2.dp.toPx())
                } else if(qv!=null) drawCircle(color,2.dp.toPx(),Offset(x(q),y(qv,a)))
            }
            if(samples.size==1) units.routeValue(m,samples.first())?.let { drawCircle(color,3.dp.toPx(),Offset(x(samples.first()),y(it,a))) }
        }
        cursor?.let { drawLine(Color.White,Offset(x(it),top),Offset(x(it),bottom),1.dp.toPx()) }
        }
    }
    shown.forEach { m ->
        val a=axes.getValue(m)
        val low=a.min+(a.max-a.min)*viewport.yMin; val high=a.min+(a.max-a.min)*viewport.yMax
        val value=cursor?.let { units.routeValue(m,it) }
        val available=samples.any { units.routeValue(m,it)!=null }
        TextButton(onClick={ axisMetric=m },contentPadding=PaddingValues(horizontal=4.dp,vertical=0.dp)) {
            Text("${if(m==primary) "Y axis · " else ""}${m.label}: ${metricText(m.key,value)} ${units.routeUnit(m)}  ·  "+
                if(available) "${"%.1f".format(low)}–${"%.1f".format(high)} ${units.routeUnit(m)}" else "No signal",
                color=seriesColors[m.ordinal%seriesColors.size],fontSize=12.sp)
        }
    }
}
