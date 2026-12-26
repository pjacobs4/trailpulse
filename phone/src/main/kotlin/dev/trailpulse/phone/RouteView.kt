package dev.trailpulse.phone

import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.view.MotionEvent
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.input.pointer.RequestDisallowInterceptTouchEvent
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.*
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.trailpulse.core.*
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.*
import org.maplibre.android.style.layers.*
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.expressions.Expression.*
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.*
import kotlin.math.*

fun routeColor(metric: RouteMetric,value: Double?,scale: RouteColorScale?=null): Int {
    if(value==null || !value.isFinite()) return AndroidColor.rgb(118,127,138)
    if(metric==RouteMetric.MODE) return listOf(0xff8796a5,0xff63d9ad,0xffffc463,0xffff7080,0xffb9a1ff).getOrElse(value.toInt()) { 0xff8796a5 }.toInt()
    val t=scale?.fraction(value) ?: ((value-(if(metric==RouteMetric.HEART) 80 else 0))/(metric.max-(if(metric==RouteMetric.HEART) 80 else 0))).coerceIn(0.0,1.0)
    return AndroidColor.HSVToColor(floatArrayOf((190-190*t).toFloat(),.75f,1f))
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable fun RouteMap(samples: List<Sample>, metric: RouteMetric, cursor: Sample?, modifier: Modifier=Modifier) {
    val disallow=remember { RequestDisallowInterceptTouchEvent() }
    val scale=remember(samples,metric) { routeColorScale(samples,metric) }
    val context=LocalContext.current
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    val view=remember { MapLibre.getInstance(context); MapView(context).apply { onCreate(null) } }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var ready by remember { mutableStateOf(false) }
    var framed by remember(samples.firstOrNull()?.at) { mutableStateOf(false) }
    fun fitRoute() {
        val coords=samples.mapNotNull { it.fix?.let { f -> LatLng(f.lat,f.lon) } }.distinct()
        val m=map ?: return
        if(coords.size>=2) m.animateCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.Builder().includes(coords).build(),50))
        else coords.firstOrNull()?.let { m.animateCamera(CameraUpdateFactory.newLatLngZoom(it,15.0)) }
    }
    DisposableEffect(view,lifecycle) {
        val observer=LifecycleEventObserver { _,e -> when(e) {
            Lifecycle.Event.ON_START->view.onStart(); Lifecycle.Event.ON_RESUME->view.onResume()
            Lifecycle.Event.ON_PAUSE->view.onPause(); Lifecycle.Event.ON_STOP->view.onStop(); else->Unit
        } }
        lifecycle.addObserver(observer)
        onDispose { disallow(false); lifecycle.removeObserver(observer); view.onPause(); view.onStop(); view.onDestroy() }
    }
    Box(modifier) {
    AndroidView(factory={ view.apply { getMapAsync { m ->
        map=m
        m.setStyle(Style.Builder().fromJson("""{"version":8,"sources":{"osm":{"type":"raster","tiles":["https://tile.openstreetmap.org/{z}/{x}/{y}.png"],"tileSize":256,"attribution":"© OpenStreetMap contributors"}},"layers":[{"id":"osm","type":"raster","source":"osm"}]}""")) { style ->
            style.addSource(GeoJsonSource("route",FeatureCollection.fromFeatures(emptyArray<Feature>())))
            style.addLayer(LineLayer("route-line","route").withProperties(lineColor(get("color")),lineWidth(5f),lineCap(Property.LINE_CAP_ROUND)))
            style.addSource(GeoJsonSource("cursor",FeatureCollection.fromFeatures(emptyArray<Feature>())))
            style.addLayer(CircleLayer("cursor-dot","cursor").withProperties(circleColor(AndroidColor.WHITE),circleRadius(7f),circleStrokeColor(AndroidColor.BLACK),circleStrokeWidth(3f)))
            ready=true
        }
    } } },modifier=Modifier.fillMaxSize().pointerInteropFilter(disallow) { event ->
        // Forward the complete native gesture while telling Compose's scrolling parent
        // to leave this stream alone. A new touch outside the map still scrolls normally.
        if(event.actionMasked==MotionEvent.ACTION_DOWN) disallow(true)
        view.dispatchTouchEvent(event)
        if(event.actionMasked==MotionEvent.ACTION_UP || event.actionMasked==MotionEvent.ACTION_CANCEL) disallow(false)
        true
    })
    Column(Modifier.align(Alignment.TopEnd).padding(8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        listOf("+" to "Zoom in","−" to "Zoom out","Fit" to "Fit whole route").forEach { (label,description) ->
            FilledTonalButton(onClick={ when(label) {
                "+" -> map?.animateCamera(CameraUpdateFactory.zoomIn())
                "−" -> map?.animateCamera(CameraUpdateFactory.zoomOut())
                else -> fitRoute()
            } },enabled=ready,modifier=Modifier.size(48.dp).semantics { contentDescription=description },contentPadding=PaddingValues(0.dp)) { Text(label) }
        }
    }
    }
    LaunchedEffect(samples,metric,cursor,ready,scale) {
        if(!ready) return@LaunchedEffect
        val m=map?:return@LaunchedEffect; val style=m.style?:return@LaunchedEffect
        val points=samples.filter { it.fix!=null }.distinctBy { it.fix!!.at }
        val stride=max(1,ceil(points.size/1800.0).toInt())
        val draw=points.filterIndexed { i,_->i%stride==0 || i==points.lastIndex }
        val features=draw.zipWithNext().mapNotNull { (a,b) ->
            if(a.segment!=b.segment || b.at-a.at>max(15000L,stride*2000L)) null
            else Feature.fromGeometry(LineString.fromLngLats(listOf(Point.fromLngLat(a.fix!!.lon,a.fix!!.lat),Point.fromLngLat(b.fix!!.lon,b.fix!!.lat)))).apply {
                addStringProperty("color","#%06X".format(routeColor(metric,metric.value(b),scale) and 0xffffff))
            }
        }
        style.getSourceAs<GeoJsonSource>("route")?.setGeoJson(FeatureCollection.fromFeatures(features))
        val selected=cursor?.fix ?: if(cursor==null) points.lastOrNull()?.fix else null
        style.getSourceAs<GeoJsonSource>("cursor")?.setGeoJson(FeatureCollection.fromFeatures(selected?.let { listOf(Feature.fromGeometry(Point.fromLngLat(it.lon,it.lat))) }?:emptyList()))
        if(!framed && points.isNotEmpty()) {
            val coords=points.map { LatLng(it.fix!!.lat,it.fix!!.lon) }
            if(coords.size>=2 && coords.distinct().size>=2) m.moveCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.Builder().includes(coords).build(),50))
            else m.moveCamera(CameraUpdateFactory.newLatLngZoom(coords.first(),15.0))
            framed=true
        }
    }
}

@Composable fun MetricPicker(metric: RouteMetric, samples: List<Sample>, units: Units=Units.METRIC, select: (RouteMetric)->Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
        RouteMetric.entries.forEach { m -> FilterChip(selected=m==metric,onClick={ select(m) },label={ Text(if(m==RouteMetric.HEART) "HR" else m.label,style=MaterialTheme.typography.labelSmall) }) }
    }
    val scale=remember(samples,metric) { routeColorScale(samples,metric) }
    if(metric==RouteMetric.MODE) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
            listOf("Off","Eco","Trail","Boost","Walk").forEachIndexed { i,label ->
                Column(horizontalAlignment=Alignment.CenterHorizontally) {
                    Box(Modifier.size(20.dp,6.dp).background(Color(routeColor(metric,i.toDouble()))))
                    Text(label,style=MaterialTheme.typography.labelSmall)
                }
            }
        }
    } else if(scale!=null) {
        fun label(value: Double): String {
            val display=if(metric==RouteMetric.SPEED && units==Units.IMPERIAL) value/1.609344 else value
            val number=if(metric in setOf(RouteMetric.GEAR,RouteMetric.BATTERY,RouteMetric.ASSIST_RAW)) "%.0f".format(display) else "%.1f".format(display)
            return "$number ${units.routeUnit(metric)}".trim()
        }
        if(scale.min==scale.max) {
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.size(32.dp,8.dp).background(Color(routeColor(metric,scale.min,scale))))
                Text("${metric.label}: ${label(scale.min)} throughout",style=MaterialTheme.typography.labelSmall)
            }
        } else {
            val colors=(0..20).map { i -> Color(routeColor(metric,scale.min+(scale.max-scale.min)*i/20,scale)) }
            Box(Modifier.fillMaxWidth().height(8.dp).background(Brush.horizontalGradient(colors)))
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                Text("Low · ${label(scale.min)}",style=MaterialTheme.typography.labelSmall)
                Text("High · ${label(scale.max)}",style=MaterialTheme.typography.labelSmall)
            }
        }
    } else Text("No ${metric.label.lowercase()} readings yet",style=MaterialTheme.typography.labelSmall)
    Text("Gray: unavailable"+if(metric!=RouteMetric.MODE && scale!=null && scale.min!=scale.max) " · Colors use this ride's range" else "",style=MaterialTheme.typography.labelSmall)
    if(metric==RouteMetric.ASSIST_RAW) Text("Uncalibrated assist byte; not a percentage.",style=MaterialTheme.typography.labelSmall)
}

@Composable fun TelemetryPlot(samples: List<Sample>,metric: RouteMetric,cursor: Sample?,units: Units=Units.METRIC) {
    val first=samples.firstOrNull()?.elapsedMs?:0; val span=((samples.lastOrNull()?.elapsedMs?:0)-first).coerceAtLeast(1)
    val values=remember(samples,metric,units) { samples.mapNotNull { units.routeValue(metric,it) } }
    val axis=remember(values,metric) { plotAxis(metric,values) }
    Text("${metric.label}   ${metricText(metric.key,cursor?.let { units.routeValue(metric,it) })} ${units.routeUnit(metric)}",style=MaterialTheme.typography.labelLarge)
    if(values.isEmpty()) Text("No recorded ${metric.label.lowercase()} signal",color=Color(0xff97a6b5),style=MaterialTheme.typography.bodySmall)
    Canvas(Modifier.fillMaxWidth().height(154.dp)) {
        val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=AndroidColor.rgb(164,181,193); textSize=11.sp.toPx() }
        val labels=axis.ticks.map { axis.label(it,metric) }
        val left=max(56.dp.toPx(),labels.maxOf { paint.measureText(it) }+12.dp.toPx())
        val right=(size.width-4.dp.toPx()).coerceAtLeast(left+1)
        val top=max(12.dp.toPx(),paint.fontSpacing/2)
        val bottom=(size.height-paint.fontSpacing-14.dp.toPx()).coerceAtLeast(top+1)
        fun x(s: Sample)=left+((s.elapsedMs-first).toDouble()/span).coerceIn(0.0,1.0).toFloat()*(right-left)
        fun y(v: Double)=bottom-((v-axis.min)/(axis.max-axis.min)).coerceIn(0.0,1.0).toFloat()*(bottom-top)
        axis.ticks.forEachIndexed { i,tick ->
            val yy=y(tick)
            drawLine(Color(0xff34434e),Offset(left-4.dp.toPx(),yy),Offset(right,yy),1.dp.toPx())
            paint.textAlign=Paint.Align.RIGHT
            drawContext.canvas.nativeCanvas.drawText(labels[i],left-8.dp.toPx(),yy-(paint.ascent()+paint.descent())/2,paint)
        }
        drawLine(Color(0xff788d9a),Offset(left,top),Offset(left,bottom),1.dp.toPx())
        paint.textAlign=Paint.Align.LEFT
        drawContext.canvas.nativeCanvas.drawText(duration(first),left,size.height-3.dp.toPx(),paint)
        paint.textAlign=Paint.Align.RIGHT
        drawContext.canvas.nativeCanvas.drawText(duration(first+span),right,size.height-3.dp.toPx(),paint)
        samples.zipWithNext().forEach { (a,b) ->
            val av=units.routeValue(metric,a); val bv=units.routeValue(metric,b)
            if(av!=null && bv!=null && a.segment==b.segment && b.at-a.at in 0..15000) {
                val color=Color(routeColor(metric,metric.value(b)))
                if(metric==RouteMetric.MODE) {
                    drawLine(color,Offset(x(a),y(av)),Offset(x(b),y(av)),2.dp.toPx())
                    drawLine(color,Offset(x(b),y(av)),Offset(x(b),y(bv)),2.dp.toPx())
                } else drawLine(color,Offset(x(a),y(av)),Offset(x(b),y(bv)),2.dp.toPx())
            }
        }
        if(samples.size==1) units.routeValue(metric,samples.first())?.let { drawCircle(Color(0xff8ff0b0),3.dp.toPx(),Offset(x(samples.first()),y(it))) }
        cursor?.let { drawLine(Color.White,Offset(x(it),top),Offset(x(it),bottom),1.dp.toPx()) }
    }
}
