package com.example.mocklocation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 在 MockLocationService 与 MainActivity 之间同步当前模拟定位运行状态。
 */
object MockLocationState {

    data class Snapshot(
        val isRunning: Boolean = false,
        val latitude: Double = 0.0,
        val longitude: Double = 0.0,
        val pushCount: Long = 0L,
        val activeProviders: List<String> = emptyList(),
        val errorMessage: String? = null,
        val needsMockAppSelection: Boolean = false
    )

    private val _state = MutableStateFlow(Snapshot())
    val state: StateFlow<Snapshot> = _state.asStateFlow()

    fun update(transform: (Snapshot) -> Snapshot) {
        _state.value = transform(_state.value)
    }

    fun clearError() {
        _state.value = _state.value.copy(
            errorMessage = null,
            needsMockAppSelection = false
        )
    }
}
