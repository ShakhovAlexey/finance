package com.shakhov.familysteps.ui

import android.annotation.SuppressLint
import android.graphics.Color as AColor
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.shakhov.familysteps.data.Place
import com.shakhov.familysteps.data.PlaceStore
import com.shakhov.familysteps.sync.FamilySync
import com.shakhov.familysteps.tracking.Tracker
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon

/** Черновик места для редактора. */
data class PlaceDraft(val id: String?, val name: String, val lat: Double?, val lon: Double?, val radius: Int, val kind: String)

@Composable
fun PlacesScreen(onBack: () -> Unit, initial: PlaceDraft? = null) {
    val c = LocalContext.current
    var editing by remember { mutableStateOf(initial) }
    var ver by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { runCatching { FamilySync.syncPlaces(c) }; ver++ }

    val e = editing
    if (e != null) {
        PlaceEditor(e, onDone = { editing = null; ver++; if (initial != null) onBack() })
        return
    }
    BackHandler(onBack = onBack)
    val places = remember(ver) { PlaceStore.all(c).sortedBy { listOf(Place.KIND_HOME, Place.KIND_WORK, Place.KIND_OTHER).indexOf(it.kind) } }
    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        TextButton(onClick = onBack) { Text("← Назад") }
        ScreenTitle("Места", "Общие для всей семьи. Время в них считается само.")
        Section {
            if (places.isEmpty()) Hint("Пока нет мест. Добавь Дом и Работу.")
            places.forEach { p ->
                Row(Modifier.fillMaxWidth().clickable {
                    editing = PlaceDraft(p.id, p.name, p.lat, p.lon, p.radius, p.kind)
                }) {
                    Column(Modifier.weight(1f)) {
                        Text(p.name, style = MaterialTheme.typography.bodyLarge)
                        Hint("${Place.kindLabel(p.kind)} · радиус ${p.radius} м")
                    }
                    Text("›", style = MaterialTheme.typography.titleLarge)
                }
            }
        }
        Button(onClick = {
            val hasHome = places.any { it.kind == Place.KIND_HOME }
            val hasWork = places.any { it.kind == Place.KIND_WORK }
            val kind = when { !hasHome -> Place.KIND_HOME; !hasWork -> Place.KIND_WORK; else -> Place.KIND_OTHER }
            editing = PlaceDraft(null, if (kind == Place.KIND_OTHER) "" else Place.kindLabel(kind), null, null,
                Place.defaultRadius(kind), kind)
        }, modifier = Modifier.fillMaxWidth()) { Text("Добавить место") }
        Hint("Места, где ты пробыл больше 15 минут, появляются на экране «Сегодня» с названием из карты — их можно сохранить.")
    }
    @Suppress("UNUSED_VARIABLE") val s = scope
}

@SuppressLint("MissingPermission")
@Composable
private fun PlaceEditor(d: PlaceDraft, onDone: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    BackHandler(onBack = onDone)
    var name by remember { mutableStateOf(d.name) }
    var kind by remember { mutableStateOf(d.kind) }
    var radius by remember { mutableFloatStateOf(d.radius.toFloat()) }
    var point by remember { mutableStateOf(if (d.lat != null && d.lon != null) GeoPoint(d.lat, d.lon) else null) }
    var busy by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var mapRef by remember { mutableStateOf<MapView?>(null) }

    // нет точки — центр на текущем месте
    LaunchedEffect(Unit) {
        if (point == null && Tracker.hasLocation(c)) {
            val loc = runCatching {
                LocationServices.getFusedLocationProviderClient(c)
                    .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null).await()
            }.getOrNull()
            if (loc != null && point == null) {
                mapRef?.controller?.animateTo(GeoPoint(loc.latitude, loc.longitude), 17.0, 600L)
            }
        }
    }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row {
            TextButton(onClick = onDone) { Text("← Отмена") }
        }
        Hint(if (point == null) "Нажми на карту, где находится место" else "Можно нажать ещё раз, чтобы передвинуть")
        Box(Modifier.fillMaxWidth().height(320.dp).clip(RoundedCornerShape(20.dp))) {
            OsmMap(point, radius.toInt(), onMap = { mapRef = it }) { point = it }
        }
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(Place.KIND_HOME, Place.KIND_WORK, Place.KIND_OTHER).forEach { k ->
                    FilterChip(selected = kind == k, onClick = {
                        if (name.isBlank() || name == Place.kindLabel(kind)) name = if (k == Place.KIND_OTHER) name else Place.kindLabel(k)
                        kind = k; radius = Place.defaultRadius(k).toFloat()
                    }, label = { Text(Place.kindLabel(k)) })
                }
            }
            OutlinedTextField(name, { name = it }, label = { Text("Название") }, singleLine = true,
                modifier = Modifier.fillMaxWidth())
            Text("Радиус: ${radius.toInt()} м", style = MaterialTheme.typography.bodyLarge)
            Slider(radius, { radius = (it / 10).toInt() * 10f }, valueRange = 50f..1000f)
            Button(
                onClick = {
                    val p = point ?: return@Button
                    busy = true
                    scope.launch {
                        runCatching {
                            FamilySync.savePlace(c, Place(
                                id = d.id ?: java.util.UUID.randomUUID().toString().take(8),
                                name = name.trim(), lat = p.latitude, lon = p.longitude,
                                radius = radius.toInt(), kind = kind
                            ))
                        }
                        busy = false
                        onDone()
                    }
                },
                enabled = !busy && point != null && name.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Сохранить") }
            if (d.id != null) OutlinedButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
                Text("Удалить место")
            }
        }
    }
    if (confirmDelete) androidx.compose.material3.AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Удалить «$name»?") },
        text = { Text("Место удалится у всей семьи. Уже посчитанное время останется.") },
        confirmButton = { TextButton(onClick = {
            confirmDelete = false
            scope.launch { runCatching { FamilySync.deletePlace(c, d.id!!) }; onDone() }
        }) { Text("Удалить") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Отмена") } }
    )
}

/** Карта OpenStreetMap с точкой и кругом радиуса. */
@Composable
fun OsmMap(point: GeoPoint?, radius: Int, onMap: (MapView) -> Unit = {}, onTap: (GeoPoint) -> Unit) {
    val ctx = LocalContext.current
    val map = remember {
        MapView(ctx).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(if (point != null) 17.0 else 13.0)
            controller.setCenter(point ?: GeoPoint(32.715, 35.325))   // Ноф а-Галиль по умолчанию
        }
    }
    val marker = remember { Marker(map).apply { setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM) } }
    val circle = remember {
        Polygon(map).apply {
            fillPaint.color = AColor.argb(50, 61, 220, 151)
            outlinePaint.color = AColor.argb(200, 18, 163, 107)
            outlinePaint.strokeWidth = 3f
        }
    }
    DisposableEffect(Unit) {
        map.overlays.add(MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint): Boolean { onTap(p); return true }
            override fun longPressHelper(p: GeoPoint): Boolean { onTap(p); return true }
        }))
        map.onResume()
        onMap(map)
        onDispose { map.onPause(); map.onDetach() }
    }
    AndroidView({ map }, Modifier.fillMaxSize()) { m ->
        m.overlays.remove(marker); m.overlays.remove(circle)
        if (point != null) {
            circle.points = Polygon.pointsAsCircle(point, radius.toDouble())
            marker.position = point
            m.overlays.add(circle); m.overlays.add(marker)
        }
        m.invalidate()
    }
}
