package ai.antigem.data.agent.kiro

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Kiro choices the app remembers: the model for new chats (blank = Kiro's own default, "auto"). */
class KiroPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("kiro_prefs", Context.MODE_PRIVATE)

    private val _model = MutableStateFlow(prefs.getString(KEY_MODEL, "").orEmpty())
    val model: StateFlow<String> = _model.asStateFlow()

    fun setModel(id: String) {
        prefs.edit().putString(KEY_MODEL, id).apply()
        _model.value = id
    }

    companion object {
        private const val KEY_MODEL = "model"
        const val DEFAULT_MODEL = "auto"
    }
}
