package com.example.wifiusage

import android.Manifest
import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Tracker.register(this)
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "sample", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SampleWorker>(15, TimeUnit.MINUTES).build()
        )
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Surface(Modifier.fillMaxSize()) { App() }
                }
            }
        }
    }
}

private val F = SimpleDateFormat("yyyy-MM-dd", Locale.US)
private fun fmtDate(c: Calendar) = F.format(c.time)

private fun fmtBytes(b: Long): String =
    if (b >= 1_073_741_824L) String.format(Locale.US, "%.2f جيجا", b / 1_073_741_824.0)
    else String.format(Locale.US, "%.1f ميجا", b / 1_048_576.0)

private fun pickDate(ctx: Context, cur: String, onPick: (String) -> Unit) {
    val c = Calendar.getInstance().apply { time = F.parse(cur)!! }
    DatePickerDialog(ctx, { _, y, m, d -> onPick(String.format(Locale.US, "%04d-%02d-%02d", y, m + 1, d)) },
        c[Calendar.YEAR], c[Calendar.MONTH], c[Calendar.DAY_OF_MONTH]).show()
}

@Composable
fun App() {
    val ctx = LocalContext.current
    val act = ctx as ComponentActivity
    var tick by remember { mutableIntStateOf(0) }
    DisposableEffect(act) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        act.lifecycle.addObserver(o)
        onDispose { act.lifecycle.removeObserver(o) }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }

    var from by remember { mutableStateOf(fmtDate(Calendar.getInstance().apply { set(Calendar.DAY_OF_MONTH, 1) })) }
    var to by remember { mutableStateOf(fmtDate(Calendar.getInstance())) }
    var sel by remember { mutableStateOf<String?>(null) }

    val usageOk = remember(tick) { Tracker.hasUsageAccess(ctx) }
    val locOk = remember(tick) { ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED }
    val bgOk = remember(tick) {
        Build.VERSION.SDK_INT < 29 ||
            ctx.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
    val sums = remember(tick, from, to) { Tracker.sample(ctx); Db.get(ctx).sums(from, to) }
    val names = remember(tick, from, to) { Db.get(ctx).ssids() }
    val shown = if (sel == null) sums else sums.filter { it.first == sel }
    val total = shown.sumOf { it.second }
    val max = (shown.maxOfOrNull { it.second } ?: 1L).coerceAtLeast(1L)

    fun preset(kind: Int) {
        val a = Calendar.getInstance(); val b = Calendar.getInstance()
        when (kind) {
            0 -> a.set(Calendar.DAY_OF_MONTH, 1)
            1 -> { a.add(Calendar.MONTH, -1); a.set(Calendar.DAY_OF_MONTH, 1)
                   b.set(Calendar.DAY_OF_MONTH, 1); b.add(Calendar.DAY_OF_MONTH, -1) }
            else -> a.add(Calendar.DAY_OF_MONTH, -29)
        }
        from = fmtDate(a); to = fmtDate(b)
    }

    LazyColumn(Modifier.safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("استهلاك الواي فاي", fontSize = 24.sp, style = MaterialTheme.typography.headlineSmall) }

        if (!usageOk) item {
            Perm("1) اسمح للتطبيق بقراءة استهلاك البيانات", "فعّل التطبيق في صفحة «الوصول إلى بيانات الاستخدام».") {
                ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }
        }
        if (!locOk) item {
            Perm("2) اسمح بالموقع", "أندرويد لا يعطي اسم الشبكة إلا بإذن الموقع (والموقع لازم يكون شغال).") {
                launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION))
            }
        } else if (!bgOk) item {
            Perm("3) اسمح بالموقع «طوال الوقت»", "عشان التسجيل يشتغل والتطبيق مقفول. اختر الموقع ثم «السماح طوال الوقت».") {
                ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName)))
            }
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("الفترة")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AssistChip(onClick = { preset(0) }, label = { Text("الشهر الحالي") })
                        AssistChip(onClick = { preset(1) }, label = { Text("الشهر الماضي") })
                        AssistChip(onClick = { preset(2) }, label = { Text("30 يوم") })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({ pickDate(ctx, from) { from = it } }, Modifier.weight(1f)) { Text("من: $from") }
                        OutlinedButton({ pickDate(ctx, to) { to = it } }, Modifier.weight(1f)) { Text("إلى: $to") }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { FilterChip(sel == null, { sel = null }, { Text("كل الشبكات") }) }
                        items(names) { n -> FilterChip(sel == n, { sel = n }, { Text(n) }) }
                    }
                }
            }
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text(fmtBytes(total), fontSize = 34.sp, color = MaterialTheme.colorScheme.primary)
                    Text(if (sel == null) "إجمالي كل الشبكات" else sel!!)
                }
            }
        }

        if (shown.isEmpty()) item {
            Text("لا توجد بيانات في هذه الفترة. التسجيل يبدأ من وقت تثبيت التطبيق وإعطائه الأذونات.")
        }
        items(shown) { (n, b) ->
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(n); Text(fmtBytes(b))
                }
                LinearProgressIndicator(progress = { b.toFloat() / max }, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun Perm(title: String, body: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(body)
            Button(onClick) { Text("فتح الإعدادات") }
        }
    }
}
