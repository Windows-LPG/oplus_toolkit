package io.github.windowslpg.oplus_toolkit.ui.screen

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.windowslpg.oplus_toolkit.data.model.HardwareCategory
import io.github.windowslpg.oplus_toolkit.data.model.HardwareItem
import io.github.windowslpg.oplus_toolkit.data.repository.HardwareParserEngine
import io.github.windowslpg.oplus_toolkit.data.repository.RuleRepository
import io.github.windowslpg.oplus_toolkit.data.root.DevInfoReader
import io.github.windowslpg.oplus_toolkit.data.root.RootShellExecutor
import io.github.windowslpg.oplus_toolkit.data.root.ScreenDetectionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = RuleRepository(application)

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    init {
        // 冷启动首帧优化：延迟 250ms 在 IO 线程执行耗时检测，避开 UI 渲染高峰
        viewModelScope.launch {
            delay(250)
            refreshAll()
        }
    }

    fun refreshAll() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, userMessage = null) }

            withContext(Dispatchers.IO) {
                val hasRoot = RootShellExecutor.isRootAvailable()
                val isCustomRules = repository.isCustomRuleActive()

                if (!hasRoot) {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isRootGranted = false,
                            isUsingCustomRules = isCustomRules,
                            userMessage = "未获取到 Root 权限，请确保应用已授予 su 权限！"
                        )
                    }
                    return@withContext
                }

                val rules = repository.loadRules()

                val screenResult = ScreenDetectionManager.detectScreen(getApplication(), rules)
                val items = HardwareCategory.entries.map { category ->
                    when (category) {
                        HardwareCategory.SCREEN -> HardwareItem(
                            category = category,
                            rawCode = screenResult.rawCode,
                            vendorName = screenResult.parsedVendor,
                            readSuccess = !screenResult.rawCode.startsWith("未能读取"),
                            detectionSource = screenResult.nodePath
                        )
                        HardwareCategory.TOUCH -> {
                            val touchResult = screenResult.touchResult
                            if (touchResult != null) {
                                HardwareItem(
                                    category = category,
                                    rawCode = touchResult.rawCode,
                                    vendorName = touchResult.parsedVendor,
                                    readSuccess = !touchResult.rawCode.startsWith("未能读取"),
                                    detectionSource = touchResult.nodePath
                                )
                            } else {
                                HardwareItem(
                                    category = category,
                                    rawCode = "未能读取到触控参数",
                                    vendorName = "未识别到触控 IC",
                                    readSuccess = false,
                                    detectionSource = "未知节点"
                                )
                            }
                        }
                        else -> {
                            val rawCode = DevInfoReader.readRawNode(category)
                            val vendorName = HardwareParserEngine.parse(category, rawCode, rules)
                            HardwareItem(
                                category = category,
                                rawCode = rawCode,
                                vendorName = vendorName,
                                readSuccess = !rawCode.startsWith("无法获取"),
                                detectionSource = category.nodePath
                            )
                        }
                    }
                }

                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isRootGranted = true,
                        hardwareList = items,
                        isUsingCustomRules = isCustomRules
                    )
                }
            }
        }
    }

    fun importRules(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isLoading = true) }
            val result = repository.importRulesFromUri(uri)
            if (result.isSuccess) {
                _uiState.update { it.copy(userMessage = "规则导入成功！") }
            } else {
                _uiState.update { it.copy(userMessage = "规则导入失败: ${result.exceptionOrNull()?.message}") }
            }
            refreshAll()
        }
    }

    fun resetRules() {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isLoading = true) }
            repository.resetToDefaultRules()
            _uiState.update { it.copy(userMessage = "已重置为内置默认规则") }
            refreshAll()
        }
    }

    fun clearUserMessage() {
        _uiState.update { it.copy(userMessage = null) }
    }
}
