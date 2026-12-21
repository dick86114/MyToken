package ai.routin.mytoken.feature.serversync

import ai.routin.mytoken.domain.model.AppError
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ServerSyncPhase {
    FORM,
    CONNECTING,
    PREVIEW,
    COMPLETED,
}

data class ServerSyncUiState(
    val phase: ServerSyncPhase = ServerSyncPhase.FORM,
    val direction: ServerSyncDirection = ServerSyncDirection.PULL,
    val address: String = "",
    val username: String = "",
    val password: String = "",
    val rememberPassword: Boolean = false,
    val passwordVisible: Boolean = false,
    val connectingMessage: String = ServerSyncProgress.CheckingServer.message,
    val mode: ServerSyncMode = ServerSyncMode.MERGE,
    val previewAddress: String = "",
    val plan: ServerSyncPlan? = null,
    val pushPlan: ServerSyncPushPlan? = null,
    val isApplying: Boolean = false,
    val applyResult: ServerSyncApplyResult? = null,
    val pushApplyResult: ServerSyncPushApplyResult? = null,
    val errorMessage: String? = null,
) {
    /** 当前输入地址是否为可解析的明文 http 地址（用于表单警告）。 */
    val usesPlainHttp: Boolean
        get() = try {
            ServerSyncAddress.parse(address).isPlainHttp
        } catch (_: ServerSyncFailure) {
            false
        }

    override fun toString(): String =
        "ServerSyncUiState(phase=$phase, direction=$direction, address=$address, username=$username, password=<redacted>, " +
            "rememberPassword=$rememberPassword, passwordVisible=$passwordVisible, " +
            "connectingMessage=$connectingMessage, mode=$mode, previewAddress=$previewAddress, " +
            "plan=$plan, pushPlan=$pushPlan, isApplying=$isApplying, applyResult=$applyResult, " +
            "pushApplyResult=$pushApplyResult, errorMessage=$errorMessage)"
}

/**
 * 状态机：表单 → 连接中 → 预览 → 完成。
 *
 * 与 macOS `ServerSyncModel` 行为对齐：
 * - 打开时恢复上次地址；若同时存在已保存密码则自动连接一次并直接进预览；
 * - 自动连接 401 清除已存密码并关闭「记住密码」，保留地址与错误提示；
 *   网络错误保留地址/密码供重试，不循环自动连接；
 * - 「记住地址」在连接成功后才保存规范化地址；「记住密码」默认关，
 *   勾选且连接成功才经加密 SecretStore 保存，取消勾选或清空地址即删除；
 * - 预览可「更换服务器」回表单，保留输入并清空本次预览数据，不动已保存记录。
 */
class ServerSyncViewModel(
    private val repository: ServerSyncRepository,
    private val settingsStore: ServerSyncSettingsStore,
) : ViewModel() {

    private val _state = MutableStateFlow(ServerSyncUiState())
    val state: StateFlow<ServerSyncUiState> = _state.asStateFlow()

    private var associatedAddress: ServerSyncAddress? = null
    private var serverCredentials: List<ServerSyncCredential> = emptyList()
    private var pushPreparation: ServerSyncPushPreparation? = null
    private var hasFetchedBackup = false
    private var inputVersion = 0
    private var addressLoadGeneration = 0
    private var connectGeneration = 0
    private var planGeneration = 0
    private var applyGeneration = 0
    private var restoreCompleted = false
    private var appeared = false
    private var autoConnectPending = false
    private var autoConnectHandled = false
    private var connectJob: Job? = null
    private var applyJob: Job? = null

    init {
        viewModelScope.launch { restoreLastAddress() }
    }

    private suspend fun restoreLastAddress() {
        val versionAtStart = inputVersion
        val lastAddress = runCatching { settingsStore.readLastAddress() }.getOrNull()
        if (lastAddress != null) {
            val lastUsername = runCatching { settingsStore.readLastUsername(lastAddress) }
                .getOrNull()
                .orEmpty()
            val savedPassword = runCatching { settingsStore.readPassword(lastAddress, lastUsername) }
                .getOrNull()
                .orEmpty()
            if (inputVersion == versionAtStart) {
                associatedAddress = lastAddress
                autoConnectPending = savedPassword.isNotEmpty()
                _state.update {
                    it.copy(
                        address = lastAddress.canonicalString,
                        username = lastUsername,
                        password = savedPassword,
                        rememberPassword = savedPassword.isNotEmpty(),
                    )
                }
            }
        }
        restoreCompleted = true
        maybeAutoConnect()
    }

    /** 页面首次显示时调用；只尝试一次自动连接（有上次地址且已存密码）。 */
    fun onAppear() {
        appeared = true
        maybeAutoConnect()
    }

    private fun maybeAutoConnect() {
        if (!appeared || !restoreCompleted || autoConnectHandled) return
        autoConnectHandled = true
        if (autoConnectPending) {
            autoConnectPending = false
            if (_state.value.phase == ServerSyncPhase.FORM) {
                beginConnect(ConnectionOrigin.AUTOMATIC)
            }
        }
    }

    fun onAddressChange(newValue: String) {
        inputVersion += 1
        _state.update { it.copy(address = newValue, errorMessage = null) }
        val trimmed = newValue.trim()
        if (trimmed.isEmpty()) {
            // 清空地址时同时删除当前关联服务端（地址 + 当前账号）的已保存密码、
            // 上次账号与上次地址记录。
            val previous = associatedAddress
            val previousUsername = _state.value.username
            associatedAddress = null
            autoConnectPending = false
            autoConnectHandled = true
            addressLoadGeneration += 1
            _state.update {
                it.copy(
                    username = "",
                    password = "",
                    rememberPassword = false,
                    passwordVisible = false,
                )
            }
            viewModelScope.launch {
                runCatching {
                    if (previous != null) {
                        settingsStore.removePassword(previous, previousUsername)
                        settingsStore.removeLastUsername(previous)
                    }
                    settingsStore.removeLastAddress()
                }
            }
            return
        }
        val parsed = try {
            ServerSyncAddress.parse(newValue)
        } catch (_: ServerSyncFailure) {
            // 输入尚未完整或暂不合法时保留当前输入，不误删已保存记录。
            return
        }
        if (parsed == associatedAddress) return
        // 地址变化视为新的服务端：旧地址的账号与密码不会自动套用到新地址，
        // 只加载新地址自己保存过的上次账号及其密码。
        associatedAddress = parsed
        autoConnectPending = false
        val generation = ++addressLoadGeneration
        val versionAtStart = inputVersion
        viewModelScope.launch {
            val lastUsername = runCatching { settingsStore.readLastUsername(parsed) }
                .getOrNull()
                .orEmpty()
            val saved = runCatching { settingsStore.readPassword(parsed, lastUsername) }
                .getOrNull()
                .orEmpty()
            if (generation != addressLoadGeneration ||
                associatedAddress != parsed ||
                inputVersion != versionAtStart
            ) {
                return@launch
            }
            _state.update {
                it.copy(
                    username = lastUsername,
                    password = saved,
                    rememberPassword = saved.isNotEmpty(),
                    passwordVisible = false,
                )
            }
        }
    }

    fun onUsernameChange(newValue: String) {
        inputVersion += 1
        _state.update { current ->
            current.copy(
                username = newValue,
                errorMessage = if (newValue.isNotEmpty()) null else current.errorMessage,
            )
        }
        val target = associatedAddress ?: try {
            ServerSyncAddress.parse(_state.value.address)
        } catch (_: ServerSyncFailure) {
            null
        } ?: return
        val usernameSnapshot = newValue.trim()
        val generation = ++addressLoadGeneration
        val versionAtStart = inputVersion
        viewModelScope.launch {
            val saved = runCatching { settingsStore.readPassword(target, usernameSnapshot) }
                .getOrNull()
                .orEmpty()
            if (generation != addressLoadGeneration ||
                associatedAddress != target ||
                inputVersion != versionAtStart ||
                _state.value.username.trim() != usernameSnapshot
            ) {
                return@launch
            }
            _state.update {
                it.copy(
                    password = saved,
                    rememberPassword = saved.isNotEmpty(),
                    passwordVisible = false,
                )
            }
        }
    }

    fun onPasswordChange(newValue: String) {
        inputVersion += 1
        _state.update { current ->
            current.copy(
                password = newValue,
                // 自动连接 401 会程序化清空密码并保留错误提示，只有用户输入新内容时才清除旧错误。
                errorMessage = if (newValue.isNotEmpty()) null else current.errorMessage,
            )
        }
    }

    fun togglePasswordVisibility() {
        _state.update { it.copy(passwordVisible = !it.passwordVisible) }
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }

    fun onRememberPasswordChange(enabled: Boolean) {
        _state.update { it.copy(rememberPassword = enabled) }
        if (enabled) return
        val target = associatedAddress ?: try {
            ServerSyncAddress.parse(_state.value.address)
        } catch (_: ServerSyncFailure) {
            null
        }
        val username = _state.value.username
        if (target != null) {
            viewModelScope.launch {
                runCatching { settingsStore.removePassword(target, username) }
            }
        }
    }

    /**
     * 切换同步方向：取消当前进行中的任务并回到表单，保留地址、密码与记住密码设置。
     * 已记住密码且页面已出现时，按新方向重新自动连接。
     */
    fun onDirectionChange(newDirection: ServerSyncDirection) {
        val current = _state.value
        if (current.direction == newDirection) return
        val hasAppeared = appeared
        connectGeneration += 1
        planGeneration += 1
        applyGeneration += 1
        connectJob?.cancel()
        connectJob = null
        applyJob?.cancel()
        applyJob = null
        pushPreparation = null
        serverCredentials = emptyList()
        hasFetchedBackup = false
        _state.update {
            it.copy(
                direction = newDirection,
                mode = ServerSyncMode.MERGE,
                phase = ServerSyncPhase.FORM,
                errorMessage = null,
                passwordVisible = false,
                connectingMessage = ServerSyncProgress.CheckingServer.message,
                plan = null,
                previewAddress = "",
                pushPlan = null,
                applyResult = null,
                pushApplyResult = null,
                isApplying = false,
            )
        }
        if (!hasAppeared) return
        autoConnectPending = false
        autoConnectHandled = true
        val updated = _state.value
        val parseable = runCatching { ServerSyncAddress.parse(updated.address) }.isSuccess
        if (updated.rememberPassword && updated.password.isNotEmpty() && parseable) {
            beginConnect(ConnectionOrigin.AUTOMATIC)
        }
    }

    fun startConnect() {
        beginConnect(ConnectionOrigin.MANUAL)
    }

    private fun beginConnect(origin: ConnectionOrigin) {
        val current = _state.value
        if (current.phase != ServerSyncPhase.FORM) return
        connectJob?.cancel()

        val parsedAddress = try {
            ServerSyncAddress.parse(current.address)
        } catch (_: ServerSyncFailure) {
            _state.update { it.copy(errorMessage = ServerSyncFailure.InvalidAddress.userMessage) }
            return
        }
        if (current.password.isEmpty()) {
            _state.update { it.copy(errorMessage = "请输入管理员密码") }
            return
        }

        associatedAddress = parsedAddress
        _state.update {
            it.copy(
                phase = ServerSyncPhase.CONNECTING,
                connectingMessage = ServerSyncProgress.CheckingServer.message,
                errorMessage = null,
                passwordVisible = false,
            )
        }
        val passwordSnapshot = current.password
        val usernameSnapshot = current.username.trim()
        val rememberSnapshot = current.rememberPassword
        val directionSnapshot = current.direction
        val isAutomatic = origin == ConnectionOrigin.AUTOMATIC
        val generation = ++connectGeneration
        connectJob = viewModelScope.launch {
            when (directionSnapshot) {
                ServerSyncDirection.PULL -> {
                    val result = repository.fetchBackup(
                        parsedAddress,
                        passwordSnapshot,
                        usernameSnapshot,
                    ) { progress ->
                        updateConnectingProgress(generation, progress)
                    }
                    if (generation != connectGeneration) return@launch
                    result.fold(
                        onSuccess = { backup ->
                            handleConnectSuccess(
                                address = parsedAddress,
                                username = usernameSnapshot,
                                password = passwordSnapshot,
                                rememberPassword = rememberSnapshot,
                                backup = backup,
                            )
                        },
                        onFailure = { cause ->
                            handleConnectFailure(
                                origin = origin,
                                address = parsedAddress,
                                username = usernameSnapshot,
                                cause = cause,
                            )
                        },
                    )
                }

                ServerSyncDirection.PUSH -> {
                    val localResult = repository.loadLocalCredentialsForPush()
                    if (generation != connectGeneration) return@launch
                    val localCredentials = localResult.getOrElse { cause ->
                        handleConnectFailure(
                            origin = origin,
                            address = parsedAddress,
                            username = usernameSnapshot,
                            cause = cause,
                            messageOverride = localCredentialsFailureMessage(cause),
                        )
                        return@launch
                    }
                    if (localCredentials.isEmpty()) {
                        handleConnectFailure(
                            origin = origin,
                            address = parsedAddress,
                            username = usernameSnapshot,
                            cause = null,
                            messageOverride = "本机没有可推送的凭证，请先添加凭证后再试",
                        )
                        return@launch
                    }
                    val result = repository.preparePush(
                        parsedAddress,
                        passwordSnapshot,
                        localCredentials,
                        usernameSnapshot,
                    ) { progress ->
                        updateConnectingProgress(generation, progress)
                    }
                    if (generation != connectGeneration) return@launch
                    result.fold(
                        onSuccess = { preparation ->
                            handlePushConnectSuccess(
                                address = parsedAddress,
                                username = usernameSnapshot,
                                password = passwordSnapshot,
                                rememberPassword = rememberSnapshot,
                                preparation = preparation,
                            )
                        },
                        onFailure = { cause ->
                            handleConnectFailure(
                                origin = origin,
                                address = parsedAddress,
                                username = usernameSnapshot,
                                cause = cause,
                            )
                        },
                    )
                }
            }
        }
    }

    private fun updateConnectingProgress(generation: Int, progress: ServerSyncProgress) {
        if (generation != connectGeneration) return
        _state.update { state ->
            if (state.phase == ServerSyncPhase.CONNECTING) {
                state.copy(connectingMessage = progress.message)
            } else {
                state
            }
        }
    }

    private suspend fun handleConnectSuccess(
        address: ServerSyncAddress,
        username: String,
        password: String,
        rememberPassword: Boolean,
        backup: ServerSyncBackup,
    ) {
        // 连接成功后才持久化规范化地址、上次账号与（勾选时的）加密密码。
        runCatching {
            settingsStore.saveLastAddress(address)
            settingsStore.saveLastUsername(address, username)
            if (rememberPassword) {
                settingsStore.savePassword(address, username, password)
            } else {
                settingsStore.removePassword(address, username)
            }
        }
        associatedAddress = address
        serverCredentials = backup.credentials
        hasFetchedBackup = true
        val mode = _state.value.mode
        val planResult = repository.buildPlan(backup.credentials, mode)
        planResult.fold(
            onSuccess = { plan ->
                _state.update {
                    it.copy(
                        phase = ServerSyncPhase.PREVIEW,
                        previewAddress = address.canonicalString,
                        plan = plan,
                        applyResult = null,
                        errorMessage = null,
                        passwordVisible = false,
                    )
                }
            },
            onFailure = { cause ->
                serverCredentials = emptyList()
                hasFetchedBackup = false
                _state.update {
                    it.copy(
                        phase = ServerSyncPhase.FORM,
                        previewAddress = "",
                        plan = null,
                        errorMessage = applyFailureMessage(cause),
                    )
                }
            },
        )
    }

    private suspend fun handlePushConnectSuccess(
        address: ServerSyncAddress,
        username: String,
        password: String,
        rememberPassword: Boolean,
        preparation: ServerSyncPushPreparation,
    ) {
        // 连接成功后才持久化规范化地址、上次账号与（勾选时的）加密密码。
        runCatching {
            settingsStore.saveLastAddress(address)
            settingsStore.saveLastUsername(address, username)
            if (rememberPassword) {
                settingsStore.savePassword(address, username, password)
            } else {
                settingsStore.removePassword(address, username)
            }
        }
        associatedAddress = address
        serverCredentials = emptyList()
        hasFetchedBackup = false
        pushPreparation = preparation
        val plan = ServerSyncPushPlanner.makePlan(preparation, _state.value.mode)
        _state.update {
            it.copy(
                phase = ServerSyncPhase.PREVIEW,
                previewAddress = address.canonicalString,
                plan = null,
                pushPlan = plan,
                applyResult = null,
                pushApplyResult = null,
                errorMessage = null,
                passwordVisible = false,
            )
        }
    }

    private suspend fun handleConnectFailure(
        origin: ConnectionOrigin,
        address: ServerSyncAddress,
        username: String,
        cause: Throwable?,
        messageOverride: String? = null,
    ) {
        val failure = cause as? ServerSyncFailure
        val message = messageOverride ?: failure?.userMessage ?: "连接服务端失败，请稍后重试"
        serverCredentials = emptyList()
        pushPreparation = null
        hasFetchedBackup = false
        if (origin == ConnectionOrigin.AUTOMATIC && failure is ServerSyncFailure.InvalidPassword) {
            runCatching { settingsStore.removePassword(address, username) }
            _state.update {
                it.copy(
                    phase = ServerSyncPhase.FORM,
                    password = "",
                    rememberPassword = false,
                    passwordVisible = false,
                    previewAddress = "",
                    plan = null,
                    pushPlan = null,
                    errorMessage = message,
                )
            }
        } else {
            _state.update {
                it.copy(
                    phase = ServerSyncPhase.FORM,
                    previewAddress = "",
                    plan = null,
                    pushPlan = null,
                    errorMessage = message,
                )
            }
        }
    }

    /** 从预览或连接中返回表单：保留地址/密码/记住密码与已保存记录，清空本次预览数据。 */
    fun returnToForm() {
        connectGeneration += 1
        planGeneration += 1
        connectJob?.cancel()
        connectJob = null
        autoConnectPending = false
        autoConnectHandled = true
        serverCredentials = emptyList()
        pushPreparation = null
        hasFetchedBackup = false
        _state.update {
            it.copy(
                phase = ServerSyncPhase.FORM,
                passwordVisible = false,
                plan = null,
                pushPlan = null,
                previewAddress = "",
                applyResult = null,
                pushApplyResult = null,
                errorMessage = null,
                isApplying = false,
                connectingMessage = ServerSyncProgress.CheckingServer.message,
            )
        }
    }

    fun onModeChange(mode: ServerSyncMode) {
        val current = _state.value
        if (current.phase != ServerSyncPhase.PREVIEW || current.mode == mode) return
        when (current.direction) {
            ServerSyncDirection.PULL -> {
                _state.update { it.copy(mode = mode, plan = null, errorMessage = null) }
                if (!hasFetchedBackup) return
                rebuildPlan()
            }

            ServerSyncDirection.PUSH -> {
                val preparation = pushPreparation
                val plan = preparation?.let { ServerSyncPushPlanner.makePlan(it, mode) }
                _state.update { it.copy(mode = mode, pushPlan = plan, errorMessage = null) }
            }
        }
    }

    private fun rebuildPlan() {
        val credentials = serverCredentials
        val mode = _state.value.mode
        val generation = ++planGeneration
        viewModelScope.launch {
            val result = repository.buildPlan(credentials, mode)
            if (generation != planGeneration) return@launch
            result.fold(
                onSuccess = { plan ->
                    _state.update { state ->
                        if (state.phase == ServerSyncPhase.PREVIEW) {
                            state.copy(plan = plan)
                        } else {
                            state
                        }
                    }
                },
                onFailure = {
                    _state.update { it.copy(errorMessage = "生成同步预览失败，请稍后重试") }
                },
            )
        }
    }

    fun apply() {
        val current = _state.value
        if (current.phase != ServerSyncPhase.PREVIEW || current.isApplying) return
        when (current.direction) {
            ServerSyncDirection.PULL -> applyPull(current)
            ServerSyncDirection.PUSH -> applyPush(current)
        }
    }

    private fun applyPull(current: ServerSyncUiState) {
        val plan = current.plan ?: return
        _state.update { it.copy(isApplying = true, errorMessage = null) }
        val generation = ++applyGeneration
        applyJob = viewModelScope.launch {
            val result = repository.apply(plan)
            if (generation != applyGeneration) return@launch
            result.fold(
                onSuccess = { applied ->
                    serverCredentials = emptyList()
                    hasFetchedBackup = false
                    planGeneration += 1
                    _state.update {
                        it.copy(
                            phase = ServerSyncPhase.COMPLETED,
                            applyResult = applied,
                            pushApplyResult = null,
                            plan = null,
                            previewAddress = "",
                            password = "",
                            passwordVisible = false,
                            isApplying = false,
                            errorMessage = null,
                        )
                    }
                },
                onFailure = { cause ->
                    _state.update {
                        it.copy(
                            isApplying = false,
                            errorMessage = applyFailureMessage(cause),
                        )
                    }
                },
            )
        }
    }

    private fun applyPush(current: ServerSyncUiState) {
        val preparation = pushPreparation ?: return
        val plan = current.pushPlan ?: return
        if (!plan.canApply) return
        _state.update { it.copy(isApplying = true, errorMessage = null) }
        val generation = ++applyGeneration
        val modeSnapshot = current.mode
        applyJob = viewModelScope.launch {
            val result = repository.applyPush(preparation, modeSnapshot)
            if (generation != applyGeneration) return@launch
            result.fold(
                onSuccess = { response ->
                    val applied = ServerSyncPushPlanner.makeApplyResult(
                        response = response,
                        preparation = preparation,
                        mode = modeSnapshot,
                    )
                    pushPreparation = null
                    serverCredentials = emptyList()
                    hasFetchedBackup = false
                    planGeneration += 1
                    _state.update {
                        it.copy(
                            phase = ServerSyncPhase.COMPLETED,
                            pushApplyResult = applied,
                            pushPlan = null,
                            plan = null,
                            previewAddress = "",
                            password = "",
                            passwordVisible = false,
                            isApplying = false,
                            errorMessage = null,
                        )
                    }
                },
                onFailure = { cause ->
                    _state.update {
                        it.copy(
                            isApplying = false,
                            errorMessage = pushApplyFailureMessage(cause),
                        )
                    }
                },
            )
        }
    }

    /** 关闭页面或完成后丢弃内存中的密码、服务端凭证与预览计划。 */
    fun cancel() {
        connectGeneration += 1
        planGeneration += 1
        applyGeneration += 1
        connectJob?.cancel()
        connectJob = null
        applyJob?.cancel()
        applyJob = null
        clearSensitiveState()
    }

    private fun clearSensitiveState() {
        serverCredentials = emptyList()
        pushPreparation = null
        hasFetchedBackup = false
        _state.update {
            it.copy(
                phase = ServerSyncPhase.FORM,
                password = "",
                passwordVisible = false,
                plan = null,
                pushPlan = null,
                previewAddress = "",
                applyResult = null,
                pushApplyResult = null,
                isApplying = false,
                errorMessage = null,
            )
        }
    }

    private fun applyFailureMessage(cause: Throwable): String = when (cause) {
        is AppError.Storage -> "应用同步失败，未保存任何更改，请稍后重试"
        else -> "应用同步失败，请稍后重试"
    }

    private fun pushApplyFailureMessage(cause: Throwable): String =
        (cause as? ServerSyncFailure)?.userMessage ?: "推送到服务器失败，请稍后重试"

    private fun localCredentialsFailureMessage(cause: Throwable): String = when (cause) {
        is ServerSyncFailure -> cause.userMessage
        else -> "读取本机凭证失败，请稍后重试"
    }

    override fun onCleared() {
        connectGeneration += 1
        planGeneration += 1
        applyGeneration += 1
        connectJob?.cancel()
        applyJob?.cancel()
        serverCredentials = emptyList()
        pushPreparation = null
        super.onCleared()
    }

    private enum class ConnectionOrigin {
        MANUAL,
        AUTOMATIC,
    }
}
