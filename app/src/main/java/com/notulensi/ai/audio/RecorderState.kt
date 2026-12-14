package com.notulensi.ai.audio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class RecStatus { IDLE, RECORDING, PAUSED }

data class RecorderUiState(
    val status: RecStatus = RecStatus.IDLE,
    val elapsedMs: Long = 0,
    /** Amplitudo ternormalisasi 0..1 untuk visualisasi waveform (terbaru di akhir). */
    val amplitudes: List<Float> = emptyList(),
    /** Terisi setelah rekaman selesai & tersimpan; UI menavigasi ke detail lalu memanggil [RecorderState.consumeFinished]. */
    val finishedId: Long? = null,
    val error: String? = null
)

/** Jembatan state antara AudioRecordingService dan UI Compose. */
object RecorderState {
    private val _state = MutableStateFlow(RecorderUiState())
    val state: StateFlow<RecorderUiState> = _state.asStateFlow()

    fun update(block: (RecorderUiState) -> RecorderUiState) = _state.update(block)

    fun consumeFinished() = _state.update { it.copy(finishedId = null, error = null) }

    fun addAmplitude(a: Float, max: Int = 120) = _state.update {
        it.copy(amplitudes = (it.amplitudes + a).takeLast(max))
    }
}
