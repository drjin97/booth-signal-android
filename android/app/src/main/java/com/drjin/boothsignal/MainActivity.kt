package com.drjin.boothsignal

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.viewModels
import androidx.compose.foundation.clickable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import android.net.Uri
import android.webkit.CookieManager
import coil.compose.AsyncImage
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

class MainActivity : ComponentActivity() {
    companion object { const val EVENT_ID_EXTRA = "event_id" }
    private val viewModel: MainViewModel by viewModels()
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private var initialSetupComplete by mutableStateOf(false)
    private var shouldShowBatteryOptimizationWarning by mutableStateOf(false)
    private var batteryOptimizationWarningRequestId by mutableStateOf(0)

    fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        syncInitialSetupState()
        shouldShowBatteryOptimizationWarning = !BatteryOptimizationHelper.isExempt(this)
        NotificationHelper(this).ensureChannel()
        setContent {
            BoothSignalTheme {
                BoothSignalRoot(
                    viewModel,
                    intent?.getStringExtra(EVENT_ID_EXTRA),
                    initialSetupComplete,
                    shouldShowBatteryOptimizationWarning,
                    batteryOptimizationWarningRequestId,
                    this@MainActivity
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        syncInitialSetupState()
        val batteryOptimizationExempt = BatteryOptimizationHelper.isExempt(this)
        shouldShowBatteryOptimizationWarning = !batteryOptimizationExempt
        if (!batteryOptimizationExempt) batteryOptimizationWarningRequestId++
        if (initialSetupComplete) viewModel.refresh()
    }

    fun syncInitialSetupState(fromSetupFlow: Boolean = false) {
        val complete = InitialSetup.isComplete(this)
        if (complete && !initialSetupComplete) viewModel.onInitialSetupComplete(fromSetupFlow)
        else if (complete && fromSetupFlow) viewModel.onInitialSetupComplete(fromSetupFlow)
        initialSetupComplete = complete
    }

    fun batteryOptimizationIntent(): Intent = runCatching { BatteryOptimizationHelper.exemptionRequest(this) }
        .getOrElse { BatteryOptimizationHelper.optimizationSettings() }

    fun openBatteryOptimizationSettings() {
        runCatching { startActivity(batteryOptimizationIntent()) }
            .onFailure { runCatching { startActivity(BatteryOptimizationHelper.optimizationSettings()) } }
    }
}

@androidx.compose.runtime.Composable
private fun BoothSignalRoot(
    vm: MainViewModel,
    notificationEventId: String?,
    initialSetupComplete: Boolean,
    shouldShowBatteryOptimizationWarning: Boolean,
    batteryOptimizationWarningRequestId: Int,
    activity: MainActivity
) {
    if (initialSetupComplete) {
        BoothSignalApp(
            vm,
            notificationEventId,
            shouldShowBatteryOptimizationWarning,
            batteryOptimizationWarningRequestId,
            activity
        )
    } else {
        InitialSetupScreen(vm, activity)
    }
}

@androidx.compose.runtime.Composable
private fun InitialSetupScreen(vm: MainViewModel, activity: MainActivity) {
    val context = LocalContext.current
    var batteryExempt by remember { mutableStateOf(BatteryOptimizationHelper.isExempt(context)) }
    var saveLocation by remember { mutableStateOf(SettingsStore(context).read().saveLocation) }
    var hasBoothSession by remember { mutableStateOf(BoothSessionStore(context).hasSession()) }
    var folderError by remember { mutableStateOf<String?>(null) }
    val batteryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        batteryExempt = BatteryOptimizationHelper.isExempt(context)
        activity.syncInitialSetupState(fromSetupFlow = true)
    }
    val loginLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        hasBoothSession = BoothSessionStore(context).hasSession()
        activity.syncInitialSetupState(fromSetupFlow = true)
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        uri?.let {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            val granted = runCatching {
                context.contentResolver.takePersistableUriPermission(it, flags)
                context.contentResolver.persistedUriPermissions.any { permission ->
                    permission.uri == it && permission.isReadPermission && permission.isWritePermission
                }
            }.getOrDefault(false)
            if (granted) {
                folderError = null
                saveLocation = it.toString()
                vm.setSaveLocation(it.toString())
                activity.syncInitialSetupState(fromSetupFlow = true)
            } else {
                folderError = "폴더 쓰기 권한을 유지할 수 없습니다. 다른 폴더를 선택해 주세요."
            }
        }
    }
    val folderReady = !saveLocation.isNullOrBlank()
    val loginEnabled = folderReady

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("처음 사용하기", style = MaterialTheme.typography.headlineMedium)
        Text(
            "안정적인 백그라운드 확인과 자동 다운로드를 위해 아래 설정을 순서대로 완료해 주세요.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        SettingsSection("1. 배터리 절약 해제", "절전 상태에서는 새 상품 확인이 늦어질 수 있습니다.") {
            Text(if (batteryExempt) "완료되었습니다." else "선택 사항입니다. 절전 상태에서는 백그라운드 작업이 늦어질 수 있습니다.")
            if (!batteryExempt) Button(onClick = {
                val requestIntent = activity.batteryOptimizationIntent()
                runCatching { batteryLauncher.launch(requestIntent) }
                    .onFailure { batteryLauncher.launch(BatteryOptimizationHelper.optimizationSettings()) }
            }) { Text("배터리 설정 열기") }
        }

        SettingsSection("2. 다운로드 폴더 설정", "상품 ZIP과 미리보기 이미지를 저장할 위치입니다.") {
            Text(if (folderReady) "폴더가 선택되었습니다." else "다운로드 폴더를 선택해 주세요.")
            Button(onClick = { folderPicker.launch(null) }) { Text("다운로드 폴더 선택") }
            folderError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }

        SettingsSection("3. BOOTH 로그인", "로그인 정보는 이 휴대폰에만 저장됩니다.") {
            Text(
                when {
                    hasBoothSession -> "로그인 세션이 저장되었습니다."
                    !loginEnabled -> "앞 단계부터 먼저 완료해 주세요."
                    else -> "자동 다운로드를 사용하려면 로그인해 주세요."
                }
            )
            Button(
                onClick = { loginLauncher.launch(Intent(context, BoothLoginActivity::class.java)) },
                enabled = loginEnabled
            ) { Text("BOOTH 로그인") }
        }

            Text(
                "다운로드 폴더와 BOOTH 로그인을 완료하면 메인 피드가 열립니다. 배터리 설정은 선택 사항이며 초기 설정 중에는 백그라운드 확인과 자동 다운로드를 시작하지 않습니다.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@androidx.compose.runtime.Composable
private fun BoothSignalApp(
    vm: MainViewModel,
    notificationEventId: String?,
    shouldShowBatteryOptimizationWarning: Boolean,
    batteryOptimizationWarningRequestId: Int,
    activity: MainActivity
) {
    val events by vm.events.collectAsState()
    val settings by vm.settings.collectAsState()
    val context = LocalContext.current
    val refreshing by vm.refreshing.collectAsState()
    val error by vm.error.collectAsState()
    var selectedId by rememberSaveable(notificationEventId) { mutableStateOf(notificationEventId) }
    var currentTab by rememberSaveable { mutableStateOf(MainTab.FEED) }
    var batteryDialogDismissed by rememberSaveable(batteryOptimizationWarningRequestId) { mutableStateOf(false) }
    val selected = events.firstOrNull { it.eventId == selectedId }
    BackHandler(enabled = selected != null || currentTab != MainTab.FEED) {
        if (selected != null) selectedId = null else currentTab = MainTab.FEED
    }
    if (shouldShowBatteryOptimizationWarning && !batteryDialogDismissed) {
        AlertDialog(
            onDismissRequest = { batteryDialogDismissed = true },
            title = { Text("배터리 절약 설정 안내") },
            text = {
                Text(
                    "배터리 절약이 켜져 있으면 앱을 닫았을 때 새 상품 확인과 자동 다운로드가 늦어질 수 있습니다. " +
                        "원활한 백그라운드 동작을 위해 배터리 최적화 제외를 설정해 주세요."
                )
            },
            confirmButton = {
                Button(onClick = {
                    batteryDialogDismissed = true
                    activity.openBatteryOptimizationSettings()
                }) { Text("배터리 절약 해제") }
            },
            dismissButton = {
                TextButton(onClick = { batteryDialogDismissed = true }) { Text("나중에") }
            }
        )
    }
    Scaffold(containerColor = MaterialTheme.colorScheme.background, topBar = {
        TopAppBar(title = { Text(if (selected != null) "상품 정보" else if (currentTab == MainTab.FEED) "BOOTH 무료 알림" else "설정") }, navigationIcon = {
            if (selected != null) TextButton(onClick = { selectedId = null }) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("뒤로")
            }
        }, colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background))
    }, bottomBar = {
        if (selected == null) NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 8.dp) {
            NavigationBarItem(
                selected = currentTab == MainTab.FEED,
                onClick = { currentTab = MainTab.FEED },
                icon = { Icon(Icons.Rounded.Home, contentDescription = null) }, label = { Text("피드") }
            )
            NavigationBarItem(
                selected = currentTab == MainTab.SETTINGS,
                onClick = { currentTab = MainTab.SETTINGS },
                icon = { Icon(Icons.Rounded.Settings, contentDescription = null) }, label = { Text("설정") }
            )
        }
    }) { padding ->
        if (selected != null) DetailScreen(selected, vm, activity, settings, Modifier.padding(padding))
        else if (currentTab == MainTab.SETTINGS) SettingsScreen(settings, vm, activity, Modifier.padding(padding))
        else FeedScreen(events, settings, context, refreshing, error, onRefresh = vm::refresh, onOpen = { selectedId = it.eventId }, onSkip = vm::skip, Modifier.padding(padding), activity)
    }
}

private enum class MainTab { FEED, SETTINGS }

@androidx.compose.runtime.Composable
internal fun FeedScreen(events: List<BoothEvent>, settings: AppSettings, context: android.content.Context, refreshing: Boolean, error: String?, onRefresh: () -> Unit, onOpen: (BoothEvent) -> Unit, onSkip: (BoothEvent) -> Unit, modifier: Modifier, activity: Activity) {
    val completedCount = events.count { it.state() == LocalState.COMPLETED }
    val activeCount = events.count { it.state() in setOf(LocalState.PENDING, LocalState.DOWNLOADING, LocalState.RETRY_WAIT) }
    Column(modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        settings.appUpdate?.let { update ->
            if (update.latestVersionCode > BuildConfig.VERSION_CODE ||
                update.minimumVersionCode?.let { BuildConfig.VERSION_CODE < it } == true
            ) {
                AppUpdateBanner(update, activity)
            }
        }
        FeedSummaryCard(events.size, completedCount, activeCount, refreshing, onRefresh)
        if (error != null) Text("새 소식을 가져오지 못했습니다: $error", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 8.dp))
        Spacer(Modifier.height(12.dp))
        if (events.isEmpty()) Text("아직 도착한 무료 상품이 없습니다.")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            events.groupBy { it.sourcePageId }.forEach { (sourcePageId, grouped) ->
                val postTitle = grouped.firstOrNull()?.title.orEmpty()
                item(key = "post-$sourcePageId") {
                    Column(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp, start = 4.dp)) {
                        Text(postTitle.ifBlank { "BOOTH 무료 항목" }, style = MaterialTheme.typography.titleLarge)
                        val postNumber = sourcePageId.substringAfter("dcinside-post:", "")
                        Text(
                            listOfNotNull(
                                postNumber.takeIf { it.isNotBlank() }?.let { "디시 #$it" },
                                "${grouped.size}개 상품",
                                grouped.firstOrNull()?.detectedAt?.let(::friendlyTime)
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                items(grouped, key = { it.eventId }) { event ->
                    Card(
                        Modifier.fillMaxWidth().clickable { onOpen(event) },
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
                        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                    ) {
                        Row(Modifier.fillMaxWidth().padding(13.dp), horizontalArrangement = Arrangement.spacedBy(13.dp), verticalAlignment = Alignment.CenterVertically) {
                            Thumbnail(event.thumbnailUri ?: event.thumbnailUrl, event.productName(), Modifier.size(88.dp))
                            Column(Modifier.weight(1f)) {
                                Text(event.productName(), style = MaterialTheme.typography.titleMedium, maxLines = 3)
                                Spacer(Modifier.height(5.dp))
                                Text("BOOTH ${event.boothId}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(8.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    StatusBadge(event, context, settings)
                                    Spacer(Modifier.weight(1f))
                                    if (event.state() != LocalState.COMPLETED) TextButton(onClick = { onSkip(event) }) { Text("건너뛰기") }
                                    Icon(Icons.Rounded.ChevronRight, contentDescription = "상품 자세히", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun FeedSummaryCard(total: Int, completed: Int, active: Int, refreshing: Boolean, onRefresh: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth()
            .background(
                Brush.linearGradient(listOf(colors.primaryContainer, colors.secondaryContainer)),
                RoundedCornerShape(28.dp)
            )
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text("무료 상품 보관함", style = MaterialTheme.typography.titleLarge, color = colors.onPrimaryContainer)
            Spacer(Modifier.height(4.dp))
            Text(
                "전체 ${total}개  ·  저장 ${completed}개" + if (active > 0) "  ·  처리 중 ${active}개" else "",
                style = MaterialTheme.typography.bodySmall, color = colors.onPrimaryContainer.copy(alpha = 0.78f)
            )
        }
        FilledTonalButton(onClick = onRefresh, enabled = !refreshing) {
            Icon(Icons.Rounded.Refresh, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text(if (refreshing) "확인 중" else "새로고침")
        }
    }
}

@androidx.compose.runtime.Composable
private fun AppUpdateBanner(update: AppUpdateInfo, activity: Activity) {
    val required = update.minimumVersionCode?.let { BuildConfig.VERSION_CODE < it } == true
    Card(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        shape = RoundedCornerShape(18.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text(if (required) "앱 업데이트가 필요합니다" else "새 앱 버전이 있습니다", fontWeight = FontWeight.Bold)
                Text(
                    if (required) "현재 버전은 더 이상 지원되지 않습니다. 최신 버전으로 업데이트해 주세요."
                    else "최신 버전${update.latestVersionName?.let { " v$it" } ?: ""}을 설치할 수 있습니다.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Button(onClick = {
                runCatching {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(update.url)))
                }
            }) { Text("업데이트") }
        }
    }
}

@androidx.compose.runtime.Composable
private fun StatusBadge(event: BoothEvent, context: android.content.Context, settings: AppSettings) {
    val state = event.state()
    val colors = MaterialTheme.colorScheme
    val (background, foreground) = when (state) {
        LocalState.COMPLETED -> colors.tertiary.copy(alpha = 0.16f) to colors.tertiary
        LocalState.DOWNLOADING, LocalState.RETRY_WAIT -> colors.primaryContainer to colors.primary
        LocalState.FAILED, LocalState.EXPIRED, LocalState.NOT_FREE -> colors.error.copy(alpha = 0.12f) to colors.error
        else -> colors.surfaceVariant to colors.onSurfaceVariant
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.background(background, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = if (state == LocalState.COMPLETED) Icons.Rounded.CheckCircle else Icons.Rounded.Downloading,
                contentDescription = null, tint = foreground, modifier = Modifier.size(15.dp)
            )
            Text(stateLabel(state), color = foreground, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
        }
        downloadStatusDetail(context, event, settings)?.let {
            Text(
                it,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 2
            )
        }
    }
}

@androidx.compose.runtime.Composable
private fun DetailScreen(event: BoothEvent, vm: MainViewModel, activity: MainActivity?, settings: AppSettings, modifier: Modifier) {
    val context = LocalContext.current
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Thumbnail(event.thumbnailUri ?: event.thumbnailUrl, event.productName(), Modifier.fillMaxWidth().height(260.dp))
        Text(event.productName(), style = MaterialTheme.typography.headlineSmall)
        if (event.displayTitle != null && event.displayTitle != event.title) {
            Text("디시 게시물: ${event.title}", style = MaterialTheme.typography.bodySmall)
        }
        Text("BOOTH 상품 번호 ${event.boothId}")
        Text("감지 시각 ${friendlyTime(event.detectedAt)}")
        Text("상태: ${stateLabel(event.state())}")
        downloadStatusDetail(context, event, settings)?.let {
            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        Button(onClick = { if (activity != null) vm.openExternal(event, activity) }) { Text("BOOTH 상품 페이지 열기") }
        if (event.state() == LocalState.DOWNLOADING) {
            Button(onClick = { vm.stopDownload(event) }) { Text("다운로드 중지") }
        } else if (event.state() == LocalState.RETRY_WAIT) {
            Text("BOOTH가 일시적으로 응답하지 않습니다. 링크가 사라질 때까지 10분마다 최대 3회씩 다시 시도합니다.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.retryDownload(event) }) { Text("지금 다시 시도") }
                Button(onClick = { vm.stopDownload(event) }) { Text("재시도 중지") }
            }
        } else if (event.state() == LocalState.FAILED || event.state() == LocalState.STOPPED) {
            Button(onClick = { vm.retryDownload(event) }) { Text("다운로드 다시 시도") }
        } else if (event.state() == LocalState.PENDING) {
            Button(onClick = { vm.startDownload(event) }) { Text("지금 다운로드") }
        }
    }
}

@androidx.compose.runtime.Composable
private fun Thumbnail(url: String?, description: String, modifier: Modifier = Modifier.size(76.dp)) {
    val shape = RoundedCornerShape(18.dp)
    if (url.isNullOrBlank()) {
        Box(
            modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceVariant)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Rounded.Image, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("미리보기", style = MaterialTheme.typography.labelSmall)
            }
        }
    } else {
        AsyncImage(
            model = url,
            contentDescription = "$description 썸네일",
            contentScale = ContentScale.Crop,
            modifier = modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceVariant)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
        )
    }
}

@androidx.compose.runtime.Composable
private fun SettingsScreen(settings: AppSettings, vm: MainViewModel, activity: MainActivity?, modifier: Modifier) {
    var ids by remember(settings.allowedBoothIds) { mutableStateOf(settings.allowedBoothIds.joinToString(", ")) }
    val context = LocalContext.current
    var folderError by remember { mutableStateOf<String?>(null) }
    var batteryExempt by remember { mutableStateOf(BatteryOptimizationHelper.isExempt(context)) }
    var hasBoothSession by remember { mutableStateOf(BoothSessionStore(context).hasSession()) }
    val batteryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        batteryExempt = BatteryOptimizationHelper.isExempt(context)
    }
    val loginLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        hasBoothSession = BoothSessionStore(context).hasSession()
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        uri?.let {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            val granted = runCatching {
                context.contentResolver.takePersistableUriPermission(it, flags)
                context.contentResolver.persistedUriPermissions.any { permission ->
                    permission.uri == it && permission.isReadPermission && permission.isWritePermission
                }
            }.getOrDefault(false)
            if (granted) {
                folderError = null
                vm.setSaveLocation(it.toString())
            } else {
                folderError = "폴더 쓰기 권한을 유지할 수 없습니다. 다른 폴더를 선택해 주세요."
            }
        }
    }
    val folderName = settings.saveLocation?.let {
        Uri.decode(Uri.parse(it).lastPathSegment.orEmpty().substringAfterLast(':')).ifBlank { "선택한 폴더" }
    }
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("앱 동작을 내 환경에 맞게 설정할 수 있습니다.", style = MaterialTheme.typography.bodyMedium)

        SettingsSection("알림과 피드 동기화", "새 무료 상품을 확인하는 방식입니다.") {
            SettingRow("알림 받기", "새 상품과 앱 업데이트, 로그인 및 다운로드 주소 오류를 알립니다.", settings.notifications, onChange = { enabled ->
                vm.setNotifications(enabled)
                if (enabled) activity?.requestNotificationPermission()
            })
            SettingRow("백그라운드 자동 확인", "앱을 열지 않아도 주기적으로 피드를 확인합니다.", settings.periodicRefresh, onChange = vm::setPeriodic)
            SettingRow("피드 확인은 Wi-Fi에서만", "모바일 데이터에서는 새 신호 확인을 기다립니다.", settings.wifiOnly, onChange = vm::setWifiOnly)
        }

        SettingsSection("BOOTH 로그인", "로그인 정보는 이 휴대폰 안에만 저장됩니다.") {
            Text(
                if (hasBoothSession) "● 로그인 세션이 저장되어 있습니다." else "○ 자동 다운로드를 사용하려면 먼저 로그인하세요.",
                color = if (hasBoothSession) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium
            )
            Button(onClick = { loginLauncher.launch(Intent(context, BoothLoginActivity::class.java)) }) {
                Text(if (hasBoothSession) "BOOTH 로그인 상태 확인" else "BOOTH 로그인")
            }
            if (hasBoothSession) TextButton(onClick = {
                DownloadCoordinator.cancelForSessionClear(context)
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
                BoothSessionStore(context).clear()
                hasBoothSession = false
            }) { Text("저장된 로그인 정보 삭제") }
        }

        SettingsSection("자동 다운로드", "상품 파일과 썸네일을 함께 저장합니다.") {
            SettingRow("새 무료 상품 자동 저장", "무료 여부를 확인한 뒤 자동으로 내려받습니다.", settings.autoDownload, onChange = vm::setAutoDownload)
            SettingRow("다운로드는 Wi-Fi에서만", "모바일 데이터 사용을 막습니다.", settings.downloadWifiOnly, onChange = vm::setDownloadWifiOnly, enabled = settings.autoDownload)
            SettingRow("충전 중에만 다운로드", "배터리 사용량을 줄일 수 있습니다.", settings.chargingOnly, onChange = vm::setChargingOnly, enabled = settings.autoDownload)
            Button(onClick = { folderPicker.launch(null) }) { Text("저장 폴더 선택") }
            Text(
                folderName?.let { "현재 저장 폴더: $it" } ?: "현재 저장 위치: 앱 전용 다운로드 폴더",
                style = MaterialTheme.typography.bodySmall
            )
            Text("상품 ZIP, 같은 이름의 미리보기 이미지, 게시물별 묶음 ZIP이 저장됩니다.", style = MaterialTheme.typography.bodySmall)
            folderError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }

        SettingsSection("백그라운드 안정성", "절전 설정에 따라 자동 확인과 다운로드가 늦어질 수 있습니다.") {
            Text(
                if (batteryExempt) "● 배터리 최적화 예외가 적용되어 있습니다."
                else "○ 배터리 최적화가 켜져 있어 백그라운드 작업이 지연될 수 있습니다.",
                color = if (batteryExempt) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium
            )
            if (!batteryExempt) Button(onClick = {
                val intent = runCatching { BatteryOptimizationHelper.exemptionRequest(context) }
                    .getOrElse { BatteryOptimizationHelper.optimizationSettings() }
                runCatching { batteryLauncher.launch(intent) }
                    .onFailure { batteryLauncher.launch(BatteryOptimizationHelper.optimizationSettings()) }
            }) { Text("백그라운드 동작 허용") }
            TextButton(onClick = { batteryLauncher.launch(BatteryOptimizationHelper.appDetails(context)) }) {
                Text("앱 배터리 설정 열기")
            }
            Text("삼성 기기에서는 배터리를 ‘제한 없음’으로 설정하고 절전 앱 목록에서 제외해 주세요.", style = MaterialTheme.typography.bodySmall)
        }

        SettingsSection("상품 필터", "비워 두면 모든 BOOTH 상품 신호를 받습니다.") {
            OutlinedTextField(
                value = ids, onValueChange = { ids = it }, modifier = Modifier.fillMaxWidth(),
                label = { Text("허용할 BOOTH 상품 번호") },
                supportingText = { Text("여러 번호는 쉼표나 줄바꿈으로 구분하세요.") }, singleLine = false
            )
            Button(onClick = { vm.setAllowedIds(ids) }) { Text("상품 필터 저장") }
        }

        SettingsSection("개인정보 보호") {
            Text(
                "BOOTH 쿠키와 로그인 정보는 서버로 전송하지 않습니다. 피드 서버에는 계정 정보, 휴대폰 식별정보, 다운로드 링크를 보내지 않습니다.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@androidx.compose.runtime.Composable
private fun SettingsSection(title: String, description: String? = null, content: @androidx.compose.runtime.Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            description?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            content()
        }
    }
}

@androidx.compose.runtime.Composable
private fun SettingRow(
    label: String,
    description: String,
    value: Boolean,
    onChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f))
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.45f))
        }
        Switch(checked = value, onCheckedChange = onChange, enabled = enabled)
    }
}

private fun stateLabel(state: LocalState): String = when (state) {
    LocalState.PENDING -> "대기 중"
    LocalState.OPENED -> "확인함"
    LocalState.DOWNLOADING -> "다운로드 중"
    LocalState.RETRY_WAIT -> "재시도 대기"
    LocalState.COMPLETED -> "저장 완료"
    LocalState.FAILED -> "실패"
    LocalState.STOPPED -> "중지됨"
    LocalState.NOT_FREE -> "무료 아님"
    LocalState.SKIPPED -> "건너뜀"
    LocalState.SERVER_REMOVED -> "서버 제외"
    LocalState.EXPIRED -> "이전 만료 기록"
}

private fun friendlyTime(value: String): String = runCatching {
    OffsetDateTime.parse(value).format(DateTimeFormatter.ofPattern("M월 d일 HH:mm"))
}.getOrDefault(value)
