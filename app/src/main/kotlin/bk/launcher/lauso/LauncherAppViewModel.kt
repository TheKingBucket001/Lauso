package bk.launcher.lauso

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.supervisorScope
import java.util.concurrent.atomic.AtomicReference

internal enum class Page { MAIN, EDIT, ABOUT }

internal data class GateState(
    val checking: Boolean = true,
    val hookReady: Boolean = false,
    val rootReady: Boolean = false,
    val hookMessage: String = "等待 Launcher 作用域检测完成",
    val rootMessage: String = "等待 Root 授权检测完成",
)

internal sealed interface UiEvent {
    data class Message(val text: String, val long: Boolean = false) : UiEvent
    data object ReturnHome : UiEvent
}

/** Owns persisted settings and in-flight commands across Activity configuration changes. */
internal class LauncherAppViewModel internal constructor(
    application: Application,
    private val savedState: SavedStateHandle,
    private val awaitDelivery: (ModuleConfig) -> Boolean,
) : AndroidViewModel(application) {
    constructor(application: Application, savedState: SavedStateHandle) : this(
        application, savedState, { ConfigurationDistribution.awaitDelivery(it) },
    )

    private enum class Operation { RULE, SETTING, REFRESH, RELOAD }

    private val context get() = getApplication<Application>()
    private val eventChannel = Channel<UiEvent>(Channel.BUFFERED)
    val events = eventChannel.receiveAsFlow()

    var gateState by mutableStateOf(GateState())
        private set
    var rules: List<SloganRule> by mutableStateOf(emptyList())
        private set
    var page by mutableStateOf(
        Page.entries.firstOrNull { it.name == savedState.get<String>(PAGE_KEY) } ?: Page.MAIN,
    )
        private set
    var editingPackageName by mutableStateOf(savedState.get<String>(EDITING_KEY))
        private set
    private var editorRevision = savedState.get<Long>(EDITOR_REVISION_KEY)
    var editorInitialRule by mutableStateOf(restoredEditorRule())
        private set
    var editorSessionId by mutableLongStateOf(savedState.get<Long>(EDITOR_SESSION_KEY) ?: 0L)
        private set
    var editorNeedsReload by mutableStateOf(page == Page.EDIT &&
        (editorRevision == null || (editingPackageName != null && editorInitialRule == null)))
        private set
    var menuStyle by mutableStateOf(MenuStyle.NATIVE)
        private set
    val translucentPanelEnabled get() = menuStyle == MenuStyle.TRANSLUCENT
    var compactMenuEnabled by mutableStateOf(false)
        private set
    var visualComfortEnabled by mutableStateOf(false)
        private set
    var disableBackdropBlurEnabled by mutableStateOf(false)
        private set
    var menuContentEnabled: Map<String, Boolean> by mutableStateOf(emptyMap())
        private set
    var reloadSourcePage: Int? by mutableStateOf(null)
        private set
    var debugModeChanging by mutableStateOf(false)
        private set

    private var operation by mutableStateOf<Operation?>(null)
    val saving get() = operation == Operation.RULE
    val busy get() = operation != null

    private var dataLoaded by mutableStateOf(false)
    private var snapshotRevision = -1L
    private var appliedSettingsSnapshot: ModuleConfig? = null
    var settingsReadFailed by mutableStateOf(false)
        private set
    private var settingsFailureGeneration = 0L
    private var storageWriteBlocked by mutableStateOf(ConfigurationRepository.isWriteBlocked)
    val settingsAvailable get() = dataLoaded
    val canManageSettings get() = dataLoaded && !settingsReadFailed && !storageWriteBlocked && !gateState.checking
        && gateState.hookReady && gateState.rootReady && !busy
    private var verificationJob: Job? = null

    init {
        DebugRuntime.state("page", page.name)
        viewModelScope.launch {
            ConfigurationRepository.current.collect { snapshot ->
                if (snapshot != null) applySettingsSnapshot(snapshot)
            }
        }
        viewModelScope.launch {
            ConfigurationRepository.writeBlocked.collect { storageWriteBlocked = it }
        }
        checkEnvironment(allowMigrationRetry = false)
    }

    fun toggleDebugMode() {
        if (debugModeChanging || settingsReadFailed || storageWriteBlocked) return
        debugModeChanging = true
        viewModelScope.launch {
            try {
                message(DebugRuntime.toggle(context))
            } catch (cancelled: CancellationException) {
                recordSettingsFailure()
                throw cancelled
            } catch (_: Exception) {
                recordSettingsFailure()
                message("调试模式保存失败，请重新读取配置", long = true)
            } finally {
                debugModeChanging = false
            }
        }
    }

    fun recheck() = checkEnvironment(allowMigrationRetry = true)

    private fun publishGateState(next: GateState) {
        gateState = next
        DebugRuntime.state("environment", if (next.checking) "checking"
            else "root=" + next.rootReady + ";hook=" + next.hookReady)
    }

    private fun checkEnvironment(allowMigrationRetry: Boolean) {
        if (busy || verificationJob?.isActive == true) return
        publishGateState(GateState())
        verificationJob = viewModelScope.launch {
            var snapshotRead = false
            try {
                val snapshot = readAndApplySettingsSnapshot(allowMigrationRetry)
                snapshotRead = true

                val (root, hook) = supervisorScope {
                    val rootResult = async {
                        runInterruptible(Dispatchers.IO) { RootAccess.check() }
                    }
                    val hook = runInterruptible(Dispatchers.IO) {
                        val delivered = awaitDelivery(snapshot)
                        delivered to (delivered && waitForLauncherVerification(context))
                    }
                    rootResult.await() to hook
                }
                val (delivered, hookReady) = hook
                publishGateState(GateState(
                    checking = false,
                    hookReady = hookReady,
                    rootReady = root.granted,
                    hookMessage = if (!delivered) {
                        "设置已读取，尚未同步到桌面，请重新检查"
                    } else if (hookReady) {
                        "Launcher 已对本次检查回执"
                    } else {
                        "未收到 Launcher 当前回执。请确认已在 LSPosed 启用 LauSo 的 Launcher 作用域，并重启 Launcher。"
                    },
                    rootMessage = if (root.granted) "已获得 uid=0"
                        else root.message.ifBlank { "Root 授权未通过" },
                ))
            } catch (cancelled: CancellationException) {
                if (!snapshotRead) recordSettingsFailure()
                publishGateState(GateState(
                    checking = false,
                    hookMessage = "环境检测已取消，请重新检查",
                    rootMessage = "Root 检测未完成",
                ))
                DebugRuntime.event("environment_cancelled", "snapshotRead=$snapshotRead")
                throw cancelled
            } catch (_: Exception) {
                DebugRuntime.event("environment_failed", "snapshotRead=$snapshotRead")
                if (!snapshotRead) recordSettingsFailure()
                publishGateState(GateState(
                    checking = false,
                    hookMessage = if (snapshotRead) "环境检测失败，请重新检查" else "设置读取失败，请重新检查",
                    rootMessage = if (snapshotRead) "Root 检测未完成" else "配置尚未确认，重新读取成功前暂停保存",
                ))
            }
        }
    }

    /** Reloads stored values without restarting the launcher or repeating environment checks. */
    fun reloadSnapshot(sourcePage: Int) {
        if (sourcePage !in 0..1 || !dataLoaded || gateState.checking || busy) return
        operation = Operation.RELOAD
        reloadSourcePage = sourcePage
        viewModelScope.launch {
            try {
                readAndApplySettingsSnapshot(allowMigrationRetry = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                recordSettingsFailure()
                DebugRuntime.event("settings_read_failed", "reloadPage=$sourcePage")
                message("设置读取失败，请重试", long = true)
            } finally {
                reloadSourcePage = null
                operation = null
            }
        }
    }

    private fun readSettingsSnapshot(allowMigrationRetry: Boolean = false): ModuleConfig =
        if (allowMigrationRetry && ConfigurationRepository.migrationRetryRequired) {
            ConfigurationRepository.retryMigration(context)
        } else {
            ConfigurationRepository.read(context)
        }

    private suspend fun readAndApplySettingsSnapshot(allowMigrationRetry: Boolean): ModuleConfig {
        val failureGeneration = settingsFailureGeneration
        val snapshot = runInterruptible(Dispatchers.IO) { readSettingsSnapshot(allowMigrationRetry) }
        if (snapshot.revision >= snapshotRevision) {
            applySettingsSnapshot(snapshot)
            // Only this explicit read can recover its preceding failures, including an equal snapshot.
            if (settingsFailureGeneration == failureGeneration) settingsReadFailed = false
        }
        return snapshot
    }

    private fun recordSettingsFailure() {
        settingsFailureGeneration++
        settingsReadFailed = true
    }

    private fun applySettingsSnapshot(snapshot: ModuleConfig) {
        if (snapshot.revision < snapshotRevision) return
        if (page == Page.EDIT && snapshot.revision != editorRevision) editorNeedsReload = true
        dataLoaded = true
        // Subscription and save delivery update values without recovering a failed operation.
        if (snapshot == appliedSettingsSnapshot) return
        appliedSettingsSnapshot = snapshot
        snapshotRevision = snapshot.revision
        rules = snapshot.rules
        menuStyle = snapshot.appearance.menuStyle
        compactMenuEnabled = snapshot.appearance.isCompact
        visualComfortEnabled = snapshot.appearance.isVisualComfort
        disableBackdropBlurEnabled = snapshot.appearance.isDisableBackdrop
        menuContentEnabled = snapshot.menu
        DebugRuntime.state("settings", "rules=${rules.size};menuStyle=${menuStyle.wireValue};compact=$compactMenuEnabled;comfort=$visualComfortEnabled;blurDisabled=$disableBackdropBlurEnabled;content=$menuContentEnabled")
    }

    fun openEditor(rule: SloganRule?) {
        if (!canWrite()) return
        val initial = if (rule == null) null else rules.firstOrNull { it.packageName == rule.packageName }
            ?: return
        beginEditor(snapshotRevision, initial)
        navigate(Page.EDIT, initial?.packageName)
    }

    /** Explicitly replaces the draft seed; a background snapshot never rebases an open editor. */
    fun reloadEditor() {
        if (page != Page.EDIT || busy) return
        val originalPackage = editingPackageName
        operation = Operation.RELOAD
        viewModelScope.launch {
            try {
                val snapshot = readAndApplySettingsSnapshot(allowMigrationRetry = true)
                check(snapshot.revision >= snapshotRevision) { "Configuration revision moved backwards" }
                val latest = originalPackage?.let { name -> snapshot.rules.firstOrNull { it.packageName == name } }
                if (originalPackage != null && latest == null) {
                    editorNeedsReload = true
                    message("这条规则已被删除，当前草稿已保留。请返回后重新添加。", long = true)
                } else {
                    beginEditor(snapshot.revision, latest)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                recordSettingsFailure()
                editorNeedsReload = true
                message("设置读取失败，当前草稿已保留，请重试", long = true)
            } finally {
                operation = null
            }
        }
    }

    private fun restoredEditorRule(): SloganRule? {
        val name = editingPackageName ?: return null
        val title = savedState.get<String>(EDITOR_TITLE_KEY) ?: return null
        val subtitle = savedState.get<String>(EDITOR_SUBTITLE_KEY) ?: return null
        val toast = savedState.get<String>(EDITOR_TOAST_KEY) ?: return null
        return SloganRule(name, title, subtitle, toast)
    }

    private fun beginEditor(revision: Long, rule: SloganRule?) {
        editorRevision = revision
        editorInitialRule = rule
        editorNeedsReload = false
        editorSessionId++
        savedState[EDITOR_REVISION_KEY] = revision
        savedState[EDITOR_SESSION_KEY] = editorSessionId
        savedState[EDITOR_TITLE_KEY] = rule?.title
        savedState[EDITOR_SUBTITLE_KEY] = rule?.subtitle
        savedState[EDITOR_TOAST_KEY] = rule?.toastMessage
    }

    private fun canWriteEditor(): Boolean {
        if (!canWrite() || page != Page.EDIT) return false
        if (editorNeedsReload || editorRevision == null || editorRevision != snapshotRevision) {
            editorNeedsReload = true
            message("配置已更改，当前草稿已保留，请先载入最新配置", long = true)
            return false
        }
        return true
    }

    fun openAbout() {
        if (!saving) navigate(Page.ABOUT, source = "about_button")
    }

    fun backToMain() {
        if (!saving) navigate(Page.MAIN, source = "back")
    }

    fun saveRule(packageName: String, title: String, subtitle: String, toastMessage: String) {
        if (!canWriteEditor()) return
        val expectedRevision = requireNotNull(editorRevision)
        val cleanPackage = packageName.trim()
        val cleanTitle = RuleStore.cleanTitle(title)
        val cleanSubtitle = RuleStore.cleanSubtitle(subtitle)
        val cleanToastMessage = RuleStore.cleanToastMessage(toastMessage)
        if (!RuleStore.isValid(cleanPackage, cleanTitle, cleanSubtitle, cleanToastMessage)) {
            message("请输入正确的应用包名和主标语")
            return
        }
        val oldPackage = editingPackageName?.takeIf { name -> rules.any { it.packageName == name } }
        val replacesExisting = rules.any { it.packageName == cleanPackage && it.packageName != oldPackage }
        if (oldPackage == null && !replacesExisting && rules.size >= RuleStore.maxRules()) {
            message("最多保存 ${RuleStore.maxRules()} 条规则")
            return
        }
        val next = rules.filterNot { it.packageName == oldPackage || it.packageName == cleanPackage }
            .toMutableList()
            .apply { add(SloganRule(cleanPackage, cleanTitle, cleanSubtitle, cleanToastMessage)) }
            .sortedBy { it.packageName }
        runConfigOperation(
            Operation.RULE,
            expectedRevision = expectedRevision,
            transform = { it.withRules(next) },
            onSuccess = { delivered ->
                navigate(Page.MAIN)
                savedMessage(delivered, "已保存")
            },
        )
    }

    fun deleteRule(rule: SloganRule) {
        if (!canWriteEditor() || editingPackageName != rule.packageName
            || rules.none { it.packageName == rule.packageName }) return
        val expectedRevision = requireNotNull(editorRevision)
        val next = rules.filterNot { it.packageName == rule.packageName }
        runConfigOperation(
            Operation.RULE,
            expectedRevision = expectedRevision,
            transform = { it.withRules(next) },
            onSuccess = { delivered ->
                navigate(Page.MAIN)
                savedMessage(delivered, "已删除")
            },
        )
    }

    fun savePopupSetting(key: String, enabled: Boolean) {
        if (!canWrite()) return
        val previous = when (key) {
            ConfigurationContract.KEY_COMPACT -> compactMenuEnabled
            ConfigurationContract.KEY_VISUAL_COMFORT -> visualComfortEnabled
            ConfigurationContract.KEY_DISABLE_BACKDROP -> disableBackdropBlurEnabled
            else -> return
        }
        if (previous == enabled) return
        runConfigOperation(
            Operation.SETTING,
            transform = { it.withBoolean(key, enabled) },
            onSuccess = { delivered -> savedMessage(delivered, "菜单外观偏好已保存，重新打开菜单后生效") },
        )
    }

    fun saveMenuStyle(style: MenuStyle) {
        if (!canWrite() || style == menuStyle) return
        runConfigOperation(
            Operation.SETTING,
            transform = { it.withMenuStyle(style) },
            onSuccess = { delivered -> savedMessage(delivered, "菜单风格已保存，重新打开菜单后生效") },
        )
    }

    fun saveMenuContent(option: String, enabled: Boolean) {
        if (!canWrite() || !MenuContentSettings.isKnown(option)) return
        val previous = menuContentEnabled[option] == true
        if (previous == enabled) return
        runConfigOperation(
            Operation.SETTING,
            transform = { it.withBoolean(ConfigurationContract.menuBooleanKey(option), enabled) },
            onSuccess = { delivered -> savedMessage(delivered, "菜单内容偏好已保存，重新打开菜单后生效") },
        )
    }

    fun refreshLauncher() {
        if (!canWrite()) return
        runRootOperation(
            Operation.REFRESH,
            command = { RootAccess.refreshLauncher() },
            failureMessage = "桌面刷新失败",
            onSuccess = {
                message("桌面正在热刷新")
                eventChannel.trySend(UiEvent.ReturnHome)
            },
        )
    }

    private fun canWrite() = canManageSettings

    private fun savedMessage(delivered: Boolean, confirmedMessage: String) {
        message(if (delivered) confirmedMessage
            else "设置已保存，但尚未同步到桌面，请重新检查", long = !delivered)
    }

    private fun runConfigOperation(kind: Operation, expectedRevision: Long = snapshotRevision,
        transform: (ModuleConfig) -> ModuleConfig, onSuccess: (Boolean) -> Unit) {
        operation = kind
        viewModelScope.launch {
            val committed = AtomicReference<ModuleConfig?>()
            var completionHandled = false
            try {
                val next = runInterruptible(Dispatchers.IO) {
                    ConfigurationRepository.update(context, expectedRevision, transform)
                        .also { committed.set(it) }
                }
                applySettingsSnapshot(next)
                DebugRuntime.event("configuration_commit", "operation=$kind;revision=${next.revision}")
                val delivered = runInterruptible(Dispatchers.IO) {
                    awaitDelivery(next)
                }
                completionHandled = true
                onSuccess(delivered)
            } catch (cancelled: CancellationException) {
                val confirmed = committed.get()
                if (confirmed == null) {
                    recordSettingsFailure()
                    if (kind == Operation.RULE) editorNeedsReload = true
                } else if (!completionHandled) {
                    applySettingsSnapshot(confirmed)
                    completionHandled = true
                    onSuccess(false)
                }
                throw cancelled
            } catch (error: Exception) {
                val confirmed = committed.get()
                if (confirmed != null) {
                    if (!completionHandled) {
                        applySettingsSnapshot(confirmed)
                        completionHandled = true
                        onSuccess(false)
                    }
                } else {
                    recordSettingsFailure()
                    if (kind == Operation.RULE) editorNeedsReload = true
                    DebugRuntime.event("configuration_commit_failed", "operation=$kind;error=${error.javaClass.simpleName}")
                    message(if (error is ConfigurationCommitUnconfirmedException) {
                        "保存结果尚未确认，请重新读取设置"
                    } else "保存失败或配置已发生变化，请重新读取设置", long = true)
                }
            } finally {
                operation = null
            }
        }
    }

    private fun runRootOperation(
        kind: Operation,
        command: () -> RootAccess.Result,
        failureMessage: String,
        onSuccess: () -> Unit,
        onFailure: () -> Unit = {},
    ) {
        operation = kind
        viewModelScope.launch {
            try {
                val result = runInterruptible(Dispatchers.IO, command)
                DebugRuntime.event("settings_write", "operation=$kind;success=${result.granted};exit=${result.exitCode}")
                if (result.granted) {
                    onSuccess()
                } else {
                    onFailure()
                    message(result.message.ifBlank { failureMessage }, long = true)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                onFailure()
                message(failureMessage, long = true)
            } finally {
                operation = null
            }
        }
    }

    private fun navigate(nextPage: Page, nextEditingPackage: String? = null, source: String = "action") {
        DebugRuntime.event("navigate", "from=$page;to=$nextPage;source=$source")
        editingPackageName = nextEditingPackage
        savedState[EDITING_KEY] = nextEditingPackage
        if (nextPage != Page.EDIT) {
            editorRevision = null
            editorInitialRule = null
            editorNeedsReload = false
            savedState[EDITOR_REVISION_KEY] = editorRevision
            savedState[EDITOR_TITLE_KEY] = null as String?
            savedState[EDITOR_SUBTITLE_KEY] = null as String?
            savedState[EDITOR_TOAST_KEY] = null as String?
        }
        page = nextPage
        savedState[PAGE_KEY] = nextPage.name
        DebugRuntime.state("page", nextPage.name)
    }

    private fun message(value: String, long: Boolean = false) {
        eventChannel.trySend(UiEvent.Message(value, long))
    }

    private companion object {
        const val PAGE_KEY = "lauso.page"
        const val EDITING_KEY = "lauso.editingPackageName"
        const val EDITOR_REVISION_KEY = "lauso.editorRevision"
        const val EDITOR_SESSION_KEY = "lauso.editorSession"
        const val EDITOR_TITLE_KEY = "lauso.editorTitle"
        const val EDITOR_SUBTITLE_KEY = "lauso.editorSubtitle"
        const val EDITOR_TOAST_KEY = "lauso.editorToast"
    }
}

private fun waitForLauncherVerification(context: Context): Boolean {
    val requestId = ModuleStatusProvider.beginLauncherVerification(context) ?: return false
    val intent = Intent(ModuleStatusProvider.ACTION_VERIFY_LAUNCHER)
        .setPackage(ModuleStatusProvider.LAUNCHER_PACKAGE)
        .putExtra(ModuleStatusProvider.EXTRA_REQUEST_ID, requestId)
    val deadline = SystemClock.elapsedRealtime() + 900L
    try {
        repeat(4) {
            if (Thread.currentThread().isInterrupted) return false
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= 0L) return false
            context.sendBroadcast(intent)
            if (ModuleStatusProvider.awaitLauncherVerification(requestId, minOf(remaining, 225L))) {
                return true
            }
        }
    } catch (_: Exception) {
        return false
    }
    return false
}
