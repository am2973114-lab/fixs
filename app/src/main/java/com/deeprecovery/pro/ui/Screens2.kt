@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.deeprecovery.pro.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.documentfile.provider.DocumentFile
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.navigation.NavController
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.deeprecovery.pro.data.FoundFile
import com.deeprecovery.pro.data.Prefs
import com.deeprecovery.pro.engine.Access
import com.deeprecovery.pro.engine.Recovery
import com.deeprecovery.pro.engine.ShizukuHelper
import com.deeprecovery.pro.engine.Verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class Prepared(val uri: Uri?, val w: Int, val h: Int, val dur: Long, val error: String?)

private fun prepare(ctx: Context, f: FoundFile): Prepared {
    val uri = Recovery.previewUri(ctx, f)
        ?: return Prepared(null, 0, 0, 0, "تعذر قراءة الملف (قد يكون Shizuku متوقفاً أو الملف لم يعد موجوداً)")
    return if (f.kind == "PHOTO") {
        val d = Verify.photoUri(ctx, uri)
        Prepared(uri, d?.get(0) ?: 0, d?.get(1) ?: 0, 0L,
            if (d == null && f.format != "heic") "الصورة تالفة أو غير قابلة للقراءة" else null)
    } else {
        val m = Verify.videoUri(ctx, uri)
        if (m == null) Prepared(uri, 0, 0, 0L, "الفيديو غير قابل للتشغيل — قد يكون تالفاً أو مشفراً (لا يمكن فك حماية المحتوى)")
        else Prepared(uri, m[1].toInt(), m[2].toInt(), m[0], null)
    }
}

@Composable
fun PreviewScreen(id: Long, nav: NavController, vm: AppVm) {
    val ctx = LocalContext.current
    var item by remember { mutableStateOf<FoundFile?>(null) }
    LaunchedEffect(id) { item = vm.get(id) }
    val f = item
    val recoverAction = rememberRecoverAction(vm)
    val prep by produceState<Prepared?>(null, f) {
        val cur = f
        value = if (cur == null) null else withContext(Dispatchers.IO) { prepare(ctx, cur) }
    }

    Screen(if (f?.kind == "VIDEO") "معاينة الفيديو" else "معاينة الصورة", { nav.popBackStack() }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Box(Modifier.fillMaxWidth().weight(1f).background(Surface1), contentAlignment = Alignment.Center) {
                val p = prep
                when {
                    f == null || p == null -> CircularProgressIndicator()
                    p.error != null || p.uri == null -> Text(p.error ?: "خطأ", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.error)
                    f.kind == "PHOTO" -> ZoomImage(p.uri!!)
                    else -> VideoPlayer(p.uri!!)
                }
            }
            if (f != null) {
                Column(Modifier.fillMaxWidth().background(Surface2).padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val p = prep
                    Text(f.name, fontWeight = FontWeight.Bold, maxLines = 1, fontSize = 13.sp)
                    Text("الحالة: ${stateLabel(f.state)}   |   الصيغة: ${f.format.uppercase()}   |   الحجم: ${fmtSize(f.size)}", fontSize = 12.sp)
                    val res = if (p != null && p.w > 0) "${p.w}×${p.h}" else "—"
                    val dur = if (f.kind == "VIDEO" && p != null && p.dur > 0) "   |   المدة: ${fmtDur(p.dur)}" else ""
                    Text("الدقة: $res$dur", fontSize = 12.sp)
                    Text("الجودة: ${qualityLabel(f)}", fontSize = 12.sp, color = if (f.state == "THUMBNAIL") Warn else MaterialTheme.colorScheme.onSurface)
                    Text("المصدر: ${f.source}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    Text("المعاينة لا تحفظ الملف في الاستديو.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(
                        onClick = { recoverAction(listOf(f)) },
                        enabled = p != null && p.error == null,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                    ) { Text(if (f.kind == "VIDEO") "استرجاع الفيديو" else "استرجاع الصورة") }
                }
            }
        }
    }
}

@Composable
private fun ZoomImage(uri: Uri) {
    val ctx = LocalContext.current
    var scale by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Box(
        Modifier.fillMaxSize().clipToBounds().pointerInput(Unit) {
            detectTransformGestures { _, pan, zoom, _ ->
                scale = (scale * zoom).coerceIn(1f, 6f)
                offset = if (scale <= 1f) Offset.Zero else offset + pan
            }
        }
    ) {
        AsyncImage(
            model = ImageRequest.Builder(ctx).data(uri).size(2048).build(),
            contentDescription = null, contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y)
        )
    }
}

@Composable
private fun VideoPlayer(uri: Uri) {
    val ctx = LocalContext.current
    val exo = remember { ExoPlayer.Builder(ctx).build() }
    DisposableEffect(Unit) { onDispose { exo.release() } }
    LaunchedEffect(uri) {
        exo.setMediaItem(MediaItem.fromUri(uri))
        exo.prepare()
    }
    AndroidView(
        factory = { c -> PlayerView(c).apply { player = exo; useController = true } },
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
fun ShizukuScreen(nav: NavController) {
    val ctx = LocalContext.current
    val shz by ShizukuHelper.state.collectAsState()
    val tick by rememberResumeTick()
    val hasMedia = remember(tick) { Access.hasMedia(ctx) }
    val allFiles = remember(tick) { Access.allFiles() }
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    LaunchedEffect(tick) { ShizukuHelper.refresh() }

    val (title, hint) = when (shz) {
        ShizukuHelper.State.READY -> "Shizuku متصل ومفوَّض ✓" to "يمكن قراءة Android/data والملفات المخفية بصلاحية shell (بدون Root)."
        ShizukuHelper.State.NO_PERMISSION -> "Shizuku يعمل — يلزم التفويض" to "اضغط «طلب التفويض» ثم وافق في نافذة Shizuku."
        ShizukuHelper.State.NOT_RUNNING -> "Shizuku مثبّت لكنه غير مشغّل" to "افتح Shizuku وشغّله (التصحيح اللاسلكي)، ثم ارجع هنا."
        ShizukuHelper.State.NOT_INSTALLED -> "Shizuku غير مثبّت" to "ثبّته من GitHub/F-Droid. التطبيق يعمل بإمكانات محدودة بدونه."
    }
    Screen("حالة Shizuku", { nav.popBackStack() }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Surface2)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, fontWeight = FontWeight.Bold)
                    Text(hint, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (shz == ShizukuHelper.State.NO_PERMISSION) Button(onClick = { ShizukuHelper.requestPermission() }) { Text("طلب التفويض") }
                        OutlinedButton(onClick = {
                            val i = ctx.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                            if (i != null) ctx.startActivity(i) else Toast.makeText(ctx, "Shizuku غير مثبّت", Toast.LENGTH_SHORT).show()
                        }) { Text("فتح Shizuku") }
                        OutlinedButton(onClick = { ShizukuHelper.refresh() }) { Text("تحديث") }
                    }
                }
            }
            Text("الصلاحيات", fontWeight = FontWeight.Bold)
            PermRow("الوصول إلى الصور والفيديوهات (MediaStore)", hasMedia, "منح") { perms.launch(Access.perms()) }
            PermRow("الوصول لكل الملفات (فحص مباشر أسرع)", allFiles, "فتح") { Access.openAllFiles(ctx) }
            Text("إعداد Shizuku على الهاتف:", fontWeight = FontWeight.Bold)
            Text("١) ثبّت تطبيق Shizuku.\n٢) فعّل خيارات المطور ثم «التصحيح اللاسلكي» (يتطلب Wi-Fi).\n٣) في Shizuku اختر «Start via Wireless debugging» واتبع خطوات الاقتران.\n٤) ارجع هنا واضغط «طلب التفويض». يجب إعادة التشغيل بعد كل إعادة تشغيل للهاتف.", fontSize = 13.sp)
        }
    }
}

@Composable
private fun PermRow(label: String, ok: Boolean, btn: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(Surface2, RoundedCornerShape(12.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text((if (ok) "✓ " else "✗ ") + label, Modifier.weight(1f), fontSize = 13.sp)
        if (!ok) Button(onClick = onClick) { Text(btn) }
    }
}

@Composable
fun SettingsScreen(nav: NavController, vm: AppVm) {
    val ctx = LocalContext.current
    var kb by remember { mutableStateOf(Prefs.minKb(ctx)) }
    var scanData by remember { mutableStateOf(Prefs.scanData(ctx)) }
    var tree by remember { mutableStateOf(Prefs.tree(ctx)) }
    var confirmClear by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            } catch (_: Throwable) {
            }
            Prefs.setTree(ctx, uri.toString())
            tree = uri.toString()
        }
    }
    val folderName = tree?.let { DocumentFile.fromTreeUri(ctx, Uri.parse(it))?.name }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("مسح نتائج الفحص؟") },
            text = { Text("سيتم حذف قائمة النتائج من التطبيق فقط، ولا يُحذف أي ملف من الجهاز.") },
            confirmButton = { TextButton(onClick = { vm.clearResults(); confirmClear = false }) { Text("مسح") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("إلغاء") } }
        )
    }
    Screen("الإعدادات", { nav.popBackStack() }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("الحد الأدنى لحجم الملف: $kb KB", fontWeight = FontWeight.Bold)
            Slider(value = kb.toFloat(), onValueChange = { kb = it.toInt() }, onValueChangeFinished = { Prefs.setMinKb(ctx, kb) }, valueRange = 1f..512f)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("فحص Android/data عبر Shizuku", Modifier.weight(1f))
                Switch(checked = scanData, onCheckedChange = { scanData = it; Prefs.setScanData(ctx, it) })
            }
            Text("مجلد الحفظ", fontWeight = FontWeight.Bold)
            Text(if (folderName != null) "$folderName/Recovered_Media" else "افتراضي: Pictures/Recovered_Media و Movies/Recovered_Media", fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { picker.launch(null) }) { Text("اختيار مجلد") }
                if (tree != null) OutlinedButton(onClick = { Prefs.setTree(ctx, null); tree = null }) { Text("الافتراضي") }
            }
            OutlinedButton(onClick = { confirmClear = true }) { Text("مسح نتائج الفحص") }
            Text("الخصوصية: كل شيء يعمل محلياً دون إنترنت، لا يُرفع أي ملف، ولا يُحذف أو يُعدَّل أي ملف أصلي أثناء الفحص أو الاسترجاع.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun HistoryScreen(nav: NavController, vm: AppVm) {
    val ctx = LocalContext.current
    val sessions by vm.sessions.collectAsState()
    Screen("سجل الفحوصات", { nav.popBackStack() }) { pad ->
        if (sessions.isEmpty()) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) { Text("لا توجد فحوصات سابقة") }
        } else {
            LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(sessions, key = { it.id }) { s ->
                    Column(Modifier.fillMaxWidth().background(Surface2, RoundedCornerShape(12.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("${modeLabel(s.mode)} — ${statusLabel(s.status)}", fontWeight = FontWeight.Bold)
                        Text(fmtDate(s.startedAt), fontSize = 12.sp)
                        Text("مفحوصة: ${s.scanned}   صور: ${s.photos}   فيديو: ${s.videos}   YouTube: ${s.youtube}", fontSize = 12.sp)
                        if (s.status == "INTERRUPTED") {
                            TextButton(onClick = { com.deeprecovery.pro.engine.ScanController.start(ctx, s.mode, s.id); nav.navigate("scan") }) { Text("متابعة الفحص") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun RecoveredScreen(nav: NavController, vm: AppVm) {
    val ctx = LocalContext.current
    val list by vm.recovered.collectAsState()
    Screen("الملفات المسترجعة", { nav.popBackStack() }) { pad ->
        if (list.isEmpty()) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) { Text("لم يتم استرجاع ملفات بعد") }
        } else {
            LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(list, key = { it.id }) { r ->
                    Row(
                        Modifier.fillMaxWidth().background(Surface2, RoundedCornerShape(12.dp)).clickable {
                            try {
                                ctx.startActivity(
                                    Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(r.uri), if (r.kind == "VIDEO") "video/*" else "image/*")
                                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                )
                            } catch (_: Throwable) {
                                Toast.makeText(ctx, "تعذر فتح الملف", Toast.LENGTH_SHORT).show()
                            }
                        }.padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        AsyncImage(model = Uri.parse(r.uri), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)))
                        Column(Modifier.weight(1f)) {
                            Text(r.name, maxLines = 1, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text("${fmtSize(r.size)} — ${fmtDate(r.time)}", fontSize = 11.sp)
                        }
                        TextButton(onClick = { vm.removeRecord(r.id) }) { Text("إزالة من السجل", fontSize = 11.sp) }
                    }
                }
            }
        }
    }
}
