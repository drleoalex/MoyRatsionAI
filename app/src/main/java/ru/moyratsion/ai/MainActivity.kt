package ru.moyratsion.ai

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

data class FoodEntry(
    val id: Long, val date: String, val meal: String, val name: String,
    val grams: Int, val kcal: Int, val protein: Double, val fat: Double, val carbs: Double
)

@OptIn(ExperimentalMaterial3Api::class)
class MainActivity : ComponentActivity() {
    private val prefs: android.content.SharedPreferences by lazy { getSharedPreferences("moy_ratsion", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                val aiController = remember { LocalAiController(applicationContext) }
                val aiState by aiController.state.collectAsState()
                var aiPrompt by remember { mutableStateOf("") }
                var selectedPhotoName by remember { mutableStateOf("") }
                var pendingCameraFile by remember { mutableStateOf<File?>(null) }
                fun analyzePhotoFile(photoFile: File) {
                    if (photoFile.exists() && photoFile.length() > 0) {
                        selectedPhotoName = photoFile.name
                        aiController.sendImage(photoFile.absolutePath, aiPrompt)
                        aiPrompt = ""
                    } else {
                        selectedPhotoName = "Не удалось получить фотографию"
                    }
                }
                val cameraCapture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
                    val captured = pendingCameraFile
                    pendingCameraFile = null
                    if (success && captured != null) analyzePhotoFile(captured)
                    else if (!success) selectedPhotoName = "Съёмка отменена"
                }
                val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
                    if (uri != null) {
                        try {
                            val extension = when (contentResolver.getType(uri)) {
                                "image/png" -> "png"
                                "image/webp" -> "webp"
                                "image/heic", "image/heif" -> "heic"
                                else -> "jpg"
                            }
                            val photoFile = File(cacheDir, "food_photo_${System.currentTimeMillis()}.$extension")
                            contentResolver.openInputStream(uri)?.use { input -> photoFile.outputStream().use { output -> input.copyTo(output) } }
                            analyzePhotoFile(photoFile)
                        } catch (e: Exception) {
                            selectedPhotoName = "Ошибка фото: ${e.localizedMessage ?: "неизвестная ошибка"}"
                        }
                    }
                }
                DisposableEffect(aiController) { onDispose { aiController.close() } }
                var entries by remember { mutableStateOf(loadEntries()) }
                var goal by remember { mutableStateOf(prefs.getString("goal", "1650") ?: "1650") }
                var age by remember { mutableStateOf(prefs.getString("age", "42") ?: "42") }
                var height by remember { mutableStateOf(prefs.getString("height", "178") ?: "178") }
                var weight by remember { mutableStateOf(prefs.getString("weight", "130") ?: "130") }
                var targetWeight by remember { mutableStateOf(prefs.getString("target", "90") ?: "90") }
                var steps by remember { mutableStateOf(prefs.getString("steps", "0") ?: "0") }
                var foodName by remember { mutableStateOf("") }
                var grams by remember { mutableStateOf("100") }
                var kcal100 by remember { mutableStateOf("") }
                var protein100 by remember { mutableStateOf("0") }
                var fat100 by remember { mutableStateOf("0") }
                var carbs100 by remember { mutableStateOf("0") }
                var meal by remember { mutableStateOf("Обед") }
                var message by remember { mutableStateOf("") }
                var selectedDate by remember { mutableStateOf(LocalDate.now().toString()) }

                val todayEntries = entries.filter { it.date == selectedDate }
                val total = todayEntries.sumOf { it.kcal }
                val goalInt = goal.toIntOrNull()?.coerceAtLeast(0) ?: 0
                val protein = todayEntries.sumOf { it.protein }
                val fat = todayEntries.sumOf { it.fat }
                val carbs = todayEntries.sumOf { it.carbs }

                Scaffold { padding ->
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item {
                            Text("Мой рацион AI", style = MaterialTheme.typography.headlineMedium)
                            Text("Офлайн-дневник питания • данные хранятся на телефоне")
                        }
                        item {
                            ElevatedCard(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Локальный ИИ — Gemma 4 E2B", style = MaterialTheme.typography.titleLarge)
                                    Text(aiState.status)
                                    if (aiState.downloading) {
                                        LinearProgressIndicator(progress = { aiState.progress / 100f }, modifier = Modifier.fillMaxWidth())
                                        Text("Загружено: ${aiState.progress}% • модель около 2,6 ГБ")
                                    }
                                    if (!aiState.ready) {
                                        Button(onClick = { aiController.downloadAndLoad() }, enabled = !aiState.downloading,
                                            modifier = Modifier.fillMaxWidth()) {
                                            Text(if (aiState.downloading) "Загрузка / запуск…" else "Загрузить и запустить ИИ")
                                        }
                                        Text("Для первой загрузки нужен интернет и примерно 3–4 ГБ свободного места. После загрузки чат работает без сети. Лучше использовать Wi‑Fi.", style = MaterialTheme.typography.bodySmall)
                                    } else {
                                        OutlinedTextField(aiPrompt, { aiPrompt = it }, label = { Text("Спроси ИИ о питании") }, modifier = Modifier.fillMaxWidth())
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                            Button(onClick = {
                                                try {
                                                    val file = File(cacheDir, "food_camera_${System.currentTimeMillis()}.jpg")
                                                    val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.fileprovider", file)
                                                    pendingCameraFile = file
                                                    cameraCapture.launch(uri)
                                                } catch (e: Exception) {
                                                    selectedPhotoName = "Не удалось открыть камеру: ${e.localizedMessage ?: "ошибка"}"
                                                }
                                            }, enabled = !aiState.busy, modifier = Modifier.weight(1f)) {
                                                Text("📷 Сфотографировать")
                                            }
                                            OutlinedButton(onClick = { photoPicker.launch("image/*") }, enabled = !aiState.busy, modifier = Modifier.weight(1f)) {
                                                Text("🖼 Галерея")
                                            }
                                        }
                                        Row(modifier = Modifier.fillMaxWidth()) {
                                            Button(onClick = { aiController.send(aiPrompt); aiPrompt = "" }, enabled = !aiState.busy && aiPrompt.isNotBlank(), modifier = Modifier.weight(1f)) {
                                                Text(if (aiState.busy) "ИИ отвечает…" else "Отправить текст")
                                            }
                                        }
                                        if (selectedPhotoName.isNotBlank()) Text("Фото: $selectedPhotoName", style = MaterialTheme.typography.bodySmall)
                                        Text("Фото анализируется локальной моделью на телефоне. Оценка калорий приблизительная; вес порции по одному фото может быть определён неточно.", style = MaterialTheme.typography.bodySmall)
                                        if (aiState.answer.isNotBlank()) Text(aiState.answer)
                                    }
                                    aiState.error?.let { Text("Ошибка: $it", color = MaterialTheme.colorScheme.error) }
                                }
                            }
                        }
                        item {
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("Итог за $selectedDate", style = MaterialTheme.typography.titleLarge)
                                    Text("$total / $goalInt ккал", style = MaterialTheme.typography.headlineSmall)
                                    LinearProgressIndicator(
                                        progress = { if (goalInt > 0) (total.toFloat() / goalInt).coerceIn(0f, 1f) else 0f },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Text(if (goalInt > total) "Осталось: ${goalInt-total} ккал" else "Превышение: ${total-goalInt} ккал")
                                    Text("Б: ${"%.1f".format(protein)} г • Ж: ${"%.1f".format(fat)} г • У: ${"%.1f".format(carbs)} г")
                                }
                            }
                            OutlinedTextField(selectedDate, { selectedDate = it }, label = { Text("Дата (ГГГГ-ММ-ДД)") }, modifier = Modifier.fillMaxWidth())
                        }
                        item {
                            Text("Добавить еду", style = MaterialTheme.typography.titleLarge)
                            OutlinedTextField(foodName, { foodName = it }, label = { Text("Название продукта или блюда") }, modifier = Modifier.fillMaxWidth())
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(grams, { grams = it.digits() }, label = { Text("Вес, г") }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                                OutlinedTextField(kcal100, { kcal100 = it.digits() }, label = { Text("Ккал на 100 г") }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(protein100, { protein100 = it.numeric() }, label = { Text("Белки /100г") }, modifier = Modifier.weight(1f))
                                OutlinedTextField(fat100, { fat100 = it.numeric() }, label = { Text("Жиры /100г") }, modifier = Modifier.weight(1f))
                                OutlinedTextField(carbs100, { carbs100 = it.numeric() }, label = { Text("Углеводы /100г") }, modifier = Modifier.weight(1f))
                            }
                            var expanded by remember { mutableStateOf(false) }
                            ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = !expanded }) {
                                OutlinedTextField(meal, {}, readOnly = true, label = { Text("Приём пищи") },
                                    modifier = Modifier.menuAnchor().fillMaxWidth())
                                ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                    listOf("Завтрак", "Обед", "Ужин", "Перекус").forEach {
                                        DropdownMenuItem(text = { Text(it) }, onClick = { meal = it; expanded = false })
                                    }
                                }
                            }
                            Button(onClick = {
                                val g = grams.toIntOrNull()
                                val k = kcal100.toIntOrNull()
                                if (foodName.isBlank() || g == null || g <= 0 || k == null) {
                                    message = "Укажи название, вес и калорийность на 100 г."
                                } else {
                                    val factor = g / 100.0
                                    val entry = FoodEntry(
                                        System.currentTimeMillis(), selectedDate, meal, foodName.trim(), g,
                                        (k * factor).toInt(),
                                        (protein100.toDoubleOrNull() ?: 0.0) * factor,
                                        (fat100.toDoubleOrNull() ?: 0.0) * factor,
                                        (carbs100.toDoubleOrNull() ?: 0.0) * factor
                                    )
                                    entries = entries + entry
                                    saveEntries(entries)
                                    foodName = ""; grams = "100"; kcal100 = ""
                                    protein100 = "0"; fat100 = "0"; carbs100 = "0"
                                    message = "Добавлено в дневник."
                                }
                            }, modifier = Modifier.fillMaxWidth()) { Text("Добавить запись") }
                            if (message.isNotBlank()) Text(message)
                            Text("Калорийность вводится на 100 г; приложение пересчитает её по весу порции.")
                        }
                        item { Text("Записи за день", style = MaterialTheme.typography.titleLarge) }
                        if (todayEntries.isEmpty()) item { Text("Пока записей нет.") }
                        items(todayEntries, key = { it.id }) { e ->
                            ElevatedCard(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(12.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Column(Modifier.weight(1f)) {
                                            Text("${e.meal}: ${e.name}", style = MaterialTheme.typography.titleMedium)
                                            Text("${e.grams} г • Б ${"%.1f".format(e.protein)} / Ж ${"%.1f".format(e.fat)} / У ${"%.1f".format(e.carbs)} г")
                                        }
                                        Text("${e.kcal} ккал")
                                    }
                                    TextButton(onClick = { entries = entries.filterNot { it.id == e.id }; saveEntries(entries) }) { Text("Удалить") }
                                }
                            }
                        }
                        item {
                            HorizontalDivider()
                            Text("Мои параметры", style = MaterialTheme.typography.titleLarge)
                            Text("Все значения можно менять. Изменения сохраняются автоматически.")
                            SettingField("Возраст, лет", age) { age = it.digits(); prefs.edit().putString("age", age).apply() }
                            SettingField("Рост, см", height) { height = it.digits(); prefs.edit().putString("height", height).apply() }
                            SettingField("Текущий вес, кг", weight) { weight = it.numeric(); prefs.edit().putString("weight", weight).apply() }
                            SettingField("Желаемый вес, кг", targetWeight) { targetWeight = it.numeric(); prefs.edit().putString("target", targetWeight).apply() }
                            SettingField("Дневная цель, ккал", goal) { goal = it.digits(); prefs.edit().putString("goal", goal).apply() }
                            SettingField("Шаги за день", steps) { steps = it.digits(); prefs.edit().putString("steps", steps).apply() }
                        }
                        item {
                            Text("Шаги: $steps • Вес: $weight кг → цель $targetWeight кг")
                            OutlinedButton(onClick = {
                                val data = JSONArray()
                                entries.forEach { e -> data.put(JSONObject()
                                    .put("id", e.id).put("date", e.date).put("meal", e.meal).put("name", e.name)
                                    .put("grams", e.grams).put("kcal", e.kcal).put("protein", e.protein)
                                    .put("fat", e.fat).put("carbs", e.carbs)) }
                                val profile = JSONObject().put("goal", goal).put("age", age).put("height", height)
                                    .put("weight", weight).put("target", targetWeight).put("steps", steps)
                                val backup = JSONObject().put("profile", profile).put("entries", data)
                                prefs.edit().putString("last_backup_preview", backup.toString(2)).apply()
                                message = "Резервная копия подготовлена во внутреннем хранилище приложения. Экспорт файлом добавим следующим этапом."
                            }, modifier = Modifier.fillMaxWidth()) { Text("Подготовить резервную копию") }
                            Text("Версия 1.0.2 • дневник хранится на телефоне. Локальная Gemma 4 E2B загружается отдельно и после этого отвечает без интернета. Ответы ИИ о калориях являются оценками.")
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun SettingField(label: String, value: String, onChange: (String) -> Unit) {
        OutlinedTextField(value, onChange, label = { Text(label) }, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
    }

    private fun String.digits() = filter { it.isDigit() }
    private fun String.numeric() = filter { it.isDigit() || it == '.' || it == ',' }.replace(',', '.')
    private fun loadEntries(): List<FoodEntry> = try {
        val a = JSONArray(prefs.getString("entries", "[]") ?: "[]")
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            FoodEntry(o.getLong("id"), o.getString("date"), o.getString("meal"), o.getString("name"),
                o.getInt("grams"), o.getInt("kcal"), o.optDouble("protein"), o.optDouble("fat"), o.optDouble("carbs"))
        }
    } catch (_: Exception) { emptyList() }

    private fun saveEntries(list: List<FoodEntry>) {
        val a = JSONArray()
        list.forEach { e -> a.put(JSONObject().put("id", e.id).put("date", e.date).put("meal", e.meal)
            .put("name", e.name).put("grams", e.grams).put("kcal", e.kcal)
            .put("protein", e.protein).put("fat", e.fat).put("carbs", e.carbs)) }
        prefs.edit().putString("entries", a.toString()).apply()
    }
}
