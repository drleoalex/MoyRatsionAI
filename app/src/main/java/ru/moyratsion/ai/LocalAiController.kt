package ru.moyratsion.ai

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Local Gemma 4 E2B runtime. Model weights are downloaded separately and never bundled in the APK. */
class LocalAiController(context: Context) {
    companion object {
        const val MODEL_BYTES = 2_481_831_936L
        const val MODEL_URL = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm"
        const val MODEL_FILE = "gemma-4-E2B-it.litertlm"
    }

    data class UiState(
        val status: String = "Модель ИИ ещё не загружена",
        val downloading: Boolean = false,
        val progress: Int = 0,
        val ready: Boolean = false,
        val busy: Boolean = false,
        val answer: String = "",
        val error: String? = null
    )

    private val appContext = context.applicationContext
    private val executor = Executors.newSingleThreadExecutor()
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()
    private var engine: Engine? = null
    private var conversation: Conversation? = null
    private val modelFile get() = File(appContext.filesDir, MODEL_FILE)

    init {
        if (modelFile.exists() && modelFile.length() == MODEL_BYTES) {
            _state.value = _state.value.copy(status = "Модель найдена. Нажми «Запустить ИИ».")
        } else if (modelFile.exists()) {
            _state.value.copy(
                  status = "Найдена неполная модель. Требуется проверка."
                 )
        }
    }

    fun downloadAndLoad() {
        if (_state.value.downloading || _state.value.busy || _state.value.ready) return
        executor.execute {
            try {
                _state.value = _state.value.copy(downloading = true, error = null, progress = 0,
                    status = if (modelFile.exists() && modelFile.length() == MODEL_BYTES) "Подготовка модели…" else "Загрузка модели Gemma 4 E2B…")
                if (!modelFile.exists() || modelFile.length() != MODEL_BYTES) downloadModel()
                _state.value = _state.value.copy(downloading = false, status = "Загрузка завершена. Запускаю локальный ИИ…")
                val candidate = Engine(EngineConfig(modelPath = modelFile.absolutePath, backend = Backend.GPU(), visionBackend = Backend.GPU(), maxNumImages = 1, cacheDir = appContext.cacheDir.absolutePath))
                try {
                    candidate.initialize()
                    engine = candidate
                } catch (gpuError: Exception) {
                    // GPU/OpenCL support varies by phone. Retry on CPU if the GPU backend is unavailable.
                    // Do not close an Engine whose initialize() failed; LiteRT-LM owns cleanup for failed initialization.
                    val cpu = Engine(EngineConfig(modelPath = modelFile.absolutePath, backend = Backend.CPU(), visionBackend = Backend.CPU(), maxNumImages = 1, cacheDir = appContext.cacheDir.absolutePath))
                    cpu.initialize()
                    engine = cpu
                }
                conversation = engine!!.createConversation(ConversationConfig(
                    systemInstruction = Contents.of("Ты — русскоязычный помощник по питанию в приложении «Мой рацион AI». Помогай вести дневник питания, объясняй калории и БЖУ, задавай уточняющие вопросы о весе порции и составе. Не выдумывай точные калории, если данных недостаточно: обозначай оценку и диапазон. Не ставь диагнозы и не заменяй врача. Отвечай кратко и понятно.")))
                _state.value = _state.value.copy(ready = true, downloading = false, status = "Локальный ИИ готов. Интернет для общения не нужен.", error = null)
            } catch (e: Exception) {
                _state.value = _state.value.copy(downloading = false, ready = false,
                    status = "Не удалось запустить ИИ", error = e.localizedMessage ?: e.javaClass.simpleName)
            }
        }
    }

   private fun downloadModel() {
    val part = File(appContext.filesDir, "$MODEL_FILE.part")
    val buffer = ByteArray(1024 * 1024)
    var attempts = 0

    if (part.length() > MODEL_BYTES) {
        error("Размер временного файла больше ожидаемого. Файл сохранён.")
    }

    while (part.length() < MODEL_BYTES && attempts < 10) {
        attempts++

        val offset = part.length()

        val connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30000
            readTimeout = 120000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "MoyRatsionAI/1.0 Android")
            setRequestProperty("Accept-Encoding", "identity")

            if (offset > 0) {
                setRequestProperty("Range", "bytes=$offset-")
            }
        }

        try {
            connection.connect()

            val code = connection.responseCode

            if (offset > 0 && code != 206) {
                error("Сервер не разрешил продолжить загрузку. HTTP $code. Данные сохранены.")
            }

            if (offset == 0L && code != 200) {
                error("Ошибка загрузки модели. HTTP $code")
            }

            if (offset > 0) {
                val range = connection.getHeaderField("Content-Range")
                if (range == null || !range.startsWith("bytes $offset-")) {
                    error("Неверный диапазон загрузки: $range")
                }

                val total = range.substringAfterLast("/")
                    .toLongOrNull()

                if (total != MODEL_BYTES) {
                    error("Размер модели на сервере не совпадает: $total")
                }
            } else if (connection.contentLengthLong > 0 &&
                connection.contentLengthLong != MODEL_BYTES) {
                error("Сервер отдаёт файл другого размера: ${connection.contentLengthLong}")
            }

            connection.inputStream.use { input ->
                java.io.FileOutputStream(part, offset > 0).buffered().use { output ->
                    while (true) {
                        val count = input.read(buffer)
                        if (count == -1) break

                        if (part.length() + count > MODEL_BYTES) {
                            error("Получено слишком много данных. Файл сохранён.")
                        }

                        output.write(buffer, 0, count)

                        val progress = (part.length() * 100 / MODEL_BYTES)
                            .toInt().coerceIn(0, 99)

                        _state.value = _state.value.copy(progress = progress)
                    }
                }
            }

        } catch (e: Exception) {
            if (attempts >= 10) {
                throw Exception(
                    "Загрузка прервана. Сохранено ${part.length()} байт. Можно продолжить. Причина: ${e.localizedMessage}"
                )
            }

            Thread.sleep(3000L * attempts)

        } finally {
            connection.disconnect()
        }
    }

    if (part.length() != MODEL_BYTES) {
        error("Загрузка не завершена. Получено ${part.length()} из $MODEL_BYTES байт. Файл сохранён.")
    }

    if (!part.renameTo(modelFile)) {
        error("Не удалось сохранить модель")
    }

    _state.value = _state.value.copy(progress = 100)
}

    fun sendImage(imagePath: String, prompt: String) {
        if (!_state.value.ready || _state.value.busy) return
        executor.execute {
            _state.value = _state.value.copy(busy = true, answer = "", error = null)
            try {
                val request = Contents.of(
                    com.google.ai.edge.litertlm.Content.ImageFile(imagePath),
                    com.google.ai.edge.litertlm.Content.Text(
                        "Проанализируй фотографию еды. Определи вероятные продукты и блюдо, примерный размер порции в граммах, " +
                        "калорийность и БЖУ. Если точный вес или состав по фото определить нельзя, честно укажи диапазон и " +
                        "попроси уточнить ингредиенты/вес. Не придумывай точные значения. Вопрос пользователя: ${prompt.ifBlank { "Что изображено и сколько здесь калорий?" }}"
                    )
                )
                runBlocking {
                    conversation!!.sendMessageAsync(request).collect { chunk ->
                        _state.value = _state.value.copy(answer = _state.value.answer + chunk.toString())
                    }
                }
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = e.localizedMessage ?: "Не удалось проанализировать фотографию")
            } finally { _state.value = _state.value.copy(busy = false) }
        }
    }

    fun send(text: String) {
        val prompt = text.trim()
        if (prompt.isEmpty() || !_state.value.ready || _state.value.busy) return
        executor.execute {
            _state.value = _state.value.copy(busy = true, answer = "", error = null)
            try {
                runBlocking {
                    conversation!!.sendMessageAsync(prompt).collect { chunk ->
                        _state.value = _state.value.copy(answer = _state.value.answer + chunk.toString())
                    }
                }
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = e.localizedMessage ?: "Ошибка ответа модели")
            } finally { _state.value = _state.value.copy(busy = false) }
        }
    }

    fun close() {
        executor.execute {
            try { conversation?.close() } catch (_: Exception) { }
            conversation = null
            try { engine?.close() } catch (_: Exception) { }
            engine = null
            executor.shutdown()
        }
    }
}
