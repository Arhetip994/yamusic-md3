package io.github.yaskorinov.yamusic.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.yaskorinov.yamusic.App
import io.github.yaskorinov.yamusic.data.Pref
import io.github.yaskorinov.yamusic.data.Settings.Companion.DEFAULT_LYRICS_ORDER
import kotlin.math.roundToInt

private val THEMES = listOf("system", "light", "dark")
private val THEME_SEGMENTS = listOf(Segment("Системная", "contrast"), Segment("Светлая", "light_mode"), Segment("Тёмная", "dark_mode"))

private val QUALITIES = listOf("auto", "lossless", "hq", "nq")
private val QUALITY_SEGMENTS = listOf(Segment("Авто"), Segment("Без потерь"), Segment("Высокое"), Segment("Обычное"))
private val QUALITY_HINTS = mapOf(
    "auto" to "FLAC по Wi-Fi, AAC по мобильной сети",
    "lossless" to "FLAC, если трек есть без потерь; иначе — AAC. Около 25 МБ на трек",
    "hq" to "AAC или MP3 высокого битрейта",
    "nq" to "Низкий битрейт — экономит трафик",
)

private val ACCENTS = listOf("#FFCC00", "#FF6D00", "#E8175D", "#9C4DFF", "#6750A4", "#00A3FF", "#00BFA5", "#1DB954")

/** Способ → название и пояснение — те же, что в настройках десктопного клиента. */
private val TRANSITIONS = listOf(
    Triple("wipe", "Шторка", "Новые цвета и фон въезжают сбоку: слева направо — следующий трек, справа налево — предыдущий"),
    Triple("ripple", "Волна от обложки", "Новые цвета и фон расходятся от обложки фигурой с волнистым краем"),
    Triple("dissolve", "Растворение", "Старые цвета и фон спокойно тают, проявляя новые"),
    Triple("liquid", "Перетекание", "Старая картинка растекается и тает неровной волной в сторону перехода"),
)
private val BACKDROPS = listOf(
    Triple("gauss", "Мягкое", "Ровное размытие без пятен и полос: обложка плавно растворяется в цвете"),
    Triple("glass", "Матовое стекло", "Обложка угадывается, как за матовым стеклом; поверх — мелкое зерно"),
    Triple("palette", "Градиент", "Без обложки: плавный градиент из цветов темы"),
    Triple("blobs", "Пятна", "Крупные цветовые пятна"),
)

private val CATEGORY_SEGMENTS = listOf(
    Segment("Оформление", "palette"),
    Segment("Музыка", "graphic_eq"),
    Segment("Тексты", "format_quote"),
    Segment("Аккаунт", "person"),
)

/** Настройки (перенос SettingsPage.qml): группы-карточки с заголовком и значком, строки «подпись — контрол». */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(app: App, contentPadding: PaddingValues, onOpenConnect: () -> Unit = {}) {
    val settings = app.settings
    val account = app.session.account
    val colors = MaterialTheme.colorScheme
    var confirmSignOut by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var selectedCategory by remember { mutableIntStateOf(0) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)
            .padding(top = contentPadding.calculateTopPadding(), bottom = contentPadding.calculateBottomPadding() + 16.dp),
    ) {
        PageTitle("Настройки")

        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Segments(CATEGORY_SEGMENTS, selectedCategory, { selectedCategory = it }, compact = true)
        }

        when (selectedCategory) {
            0 -> {
                SettingsCard("Внешний вид", "palette") {
                    val theme by settings.themeMode.flow.collectAsStateWithLifecycle()
                    SettingRow("Тема", stacked = true) {
                        Segments(THEME_SEGMENTS, THEMES.indexOf(theme), { settings.themeMode.value = THEMES[it] }, compact = true)
                    }
                    val fromCover by settings.accentFromCover.flow.collectAsStateWithLifecycle()
                    Toggle("Цвет из обложки", "Приложение перекрашивается под обложку играющего трека", settings.accentFromCover)
                    val seed by settings.customSeed.flow.collectAsStateWithLifecycle()
                    SettingRow("Акцентный цвет", if (fromCover) "Когда ничего не играет" else "Основной цвет приложения", stacked = true) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (accent in ACCENTS) {
                                val current = seed.equals(accent, ignoreCase = true)
                                MorphShape(
                                    if (current) Shapes.Cookie6 else Shapes.Circle,
                                    Color(android.graphics.Color.parseColor(accent)),
                                    Modifier.size(32.dp).clickable(remember { MutableInteractionSource() }, indication = null) { settings.customSeed.value = accent },
                                ) {
                                    if (current) MorphShape(Shapes.Circle, Color.White, Modifier.size(12.dp))
                                }
                            }
                        }
                    }
                    Choice("Цветовая схема", SCHEME_VARIANTS.map { Triple(it.first, it.second, "") }, settings.schemeVariant)
                    Choice("Смена цветов и фона", TRANSITIONS, settings.trackTransition)
                    val backdrop by settings.backdropMode.flow.collectAsStateWithLifecycle()
                    Choice("Фон из обложки", BACKDROPS, settings.backdropMode)
                    val blur by settings.nowPlayingBlur.flow.collectAsStateWithLifecycle()
                    SettingRow(
                        "Размытие фона плеера",
                        if (backdrop == "palette") "Градиент от обложки не зависит"
                        else "${(blur * 100).roundToInt()} % · 0 — чёткая обложка, 100 — только цвет",
                        stacked = true,
                        modifier = Modifier.alpha(if (backdrop == "palette") 0.5f else 1f),
                    ) {
                        Steps(blur, 0f..1f, 19, enabled = backdrop != "palette") { settings.nowPlayingBlur.value = (it * 20).roundToInt() / 20f }
                    }
                    val drift by settings.nowPlayingDrift.flow.collectAsStateWithLifecycle()
                    SettingRow(
                        "Плавание размытия",
                        if (drift > 0) "${(drift * 100).roundToInt()} % · цвета фона медленно переливаются, пока играет музыка"
                        else "Выключено — размытие неподвижно",
                        stacked = true,
                    ) {
                        Steps(drift, 0f..1f, 19) { settings.nowPlayingDrift.value = (it * 20).roundToInt() / 20f }
                    }
                    Toggle("Рамка обложки вращается", "Пока играет музыка, фигурная рамка обложки медленно крутится; сама картинка стоит", settings.coverSpin)
                    Toggle("Обложка дышит в такт", "В полноэкранном плеере обложка слегка пульсирует по громкости музыки", settings.coverPulse)
                    Toggle("Атмосферный фон", "Размытая обложка играющего трека за всем приложением — слабым цветным свечением", settings.ambientBackground)
                }
            }
            1 -> {
                Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    SettingsCard("Воспроизведение", "graphic_eq") {
                        val quality by settings.quality.flow.collectAsStateWithLifecycle()
                        SettingRow("Качество звука", QUALITY_HINTS[quality].orEmpty(), stacked = true) {
                            Segments(QUALITY_SEGMENTS, QUALITIES.indexOf(quality), { settings.quality.value = QUALITIES[it] }, compact = true)
                        }
                        Toggle(
                            "Восстановление недоступных треков",
                            "Использовать базу F_ckCensor и искать доступные переиздания в Яндекс Музыке",
                            settings.censorEnabled,
                        )
                        val crossfade by settings.crossfade.flow.collectAsStateWithLifecycle()
                        SettingRow(
                            "Плавный переход между треками",
                            if (crossfade > 0) "Следующий трек начинается за $crossfade с до конца текущего и плавно сменяет его"
                            else "Выключен — треки идут друг за другом без пауз",
                            stacked = true,
                        ) {
                            Steps(crossfade.toFloat(), 0f..12f, 11) { settings.crossfade.value = it.roundToInt() }
                        }
                        Toggle(
                            "Исключать ИИ-треки",
                            "Не включать и автоматически пропускать треки нейросетей (Suno, Udio и др.) в Моей волне и рекомендациях",
                            settings.excludeAiTracks,
                        )
                    }

                    SettingsCard("YaMusic Connect", "devices") {
                        val activeDev by app.connect.activeDevice.collectAsStateWithLifecycle()
                        Surface(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable { onOpenConnect() },
                            color = colors.surfaceContainerHighest,
                            shape = RoundedCornerShape(18.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Box(
                                    Modifier.size(42.dp).clip(CircleShape).background(if (activeDev != null) colors.primary else colors.surfaceContainerHigh),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Symbol("devices", tint = if (activeDev != null) colors.onPrimary else colors.primary)
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "YaMusic Connect",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        if (activeDev != null) "Подключено: ${activeDev?.name}" else "Синхронизация с ПК, пульт и передача музыки",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurfaceVariant
                                    )
                                }
                                Symbol("chevron_right", tint = colors.onSurfaceVariant)
                            }
                        }
                    }

                    SpotifyCanvasSettingsCard(settings)

                    SettingsCard("Офлайн и кэш", "download") {
                        val done by app.downloads.done.collectAsStateWithLifecycle()
                        val pending by app.downloads.pending.collectAsStateWithLifecycle()
                        val status by app.downloads.status.collectAsStateWithLifecycle()
                        val megabytes = done.values.sumOf { it.size } / (1024 * 1024)
                        SettingRow(
                            "Скачано: ${tracksCount(done.size)}" + if (megabytes > 0) " · $megabytes МБ" else "",
                            when {
                                pending.isNotEmpty() && status.isNotEmpty() -> "В очереди ещё ${pending.size}. $status"
                                pending.isNotEmpty() -> "Скачивается, в очереди ещё ${pending.size}"
                                status.isNotEmpty() -> status
                                else -> "Скачанные треки играют без сети. Кнопка скачивания — в шапке плейлиста или альбома"
                            },
                        )
                        OutlinedButton(
                            onClick = { app.downloads.cacheCensorVersions() },
                            enabled = done.isNotEmpty() || pending.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Symbol("refresh", size = 18.dp)
                            Spacer(Modifier.width(6.dp))
                            Text("Кэшировать версии F_ckCensor")
                        }
                        Toggle("Только по Wi-Fi", "Не тратить мобильный трафик на скачивание", settings.downloadOnWifiOnly)
                        Toggle("Скачивать избранное при воспроизведении", "Если играет трек из «Мне нравится» и он ещё не сохранён — скачать его", settings.autoDownloadLikedOnPlay)
                        Toggle("Скачивать при лайке", "Автоматически ставить трек на скачивание при нажатии лайка", settings.autoDownloadOnLike)
                        if (done.isNotEmpty() || pending.isNotEmpty()) {
                            TextButton(onClick = { confirmClear = true }) { Text("Удалить всё скачанное") }
                        }
                    }
                }
            }
            2 -> {
                SettingsCard("Тексты песен", "format_quote") {
                    val orderStr by settings.lyricsProvidersOrder.flow.collectAsStateWithLifecycle()
                    val enabledStr by settings.enabledLyricsProviders.flow.collectAsStateWithLifecycle()
                    var cacheCleared by remember { mutableStateOf(false) }

                    SettingRow(
                        "Источники текстов",
                        "Порядок опроса баз данных при поиске синхронного текста. Текст берётся из первого ответившего источника.",
                        stacked = true,
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilledTonalButton(
                                onClick = {
                                    settings.lyricsProvidersOrder.value = DEFAULT_LYRICS_ORDER
                                    settings.enabledLyricsProviders.value = DEFAULT_LYRICS_ORDER
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Symbol("refresh", size = 18.dp)
                                Spacer(Modifier.width(6.dp))
                                Text("Сбросить порядок")
                            }
                            OutlinedButton(
                                onClick = {
                                    app.lyrics.clearCache()
                                    cacheCleared = true
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Symbol("delete_outline", size = 18.dp)
                                Spacer(Modifier.width(6.dp))
                                Text(if (cacheCleared) "Кэш очищен" else "Очистить кэш")
                            }
                        }
                    }

                    val currentList = remember(orderStr, enabledStr) {
                        getOrderedProviders(orderStr, enabledStr)
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        currentList.forEachIndexed { index, item ->
                            Surface(
                                modifier = Modifier.fillMaxWidth().alpha(if (item.enabled) 1f else 0.55f),
                                shape = RoundedCornerShape(16.dp),
                                color = if (item.enabled) colors.surfaceContainerHighest else colors.surfaceContainerLow,
                                border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.35f)),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Checkbox(
                                        checked = item.enabled,
                                        onCheckedChange = { toggleProvider(app, item.info.id, it) },
                                    )
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text(
                                                "${index + 1}. ${item.info.name}",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (item.enabled) colors.onSurface else colors.onSurfaceVariant,
                                            )
                                            if (item.info.badge.isNotEmpty()) {
                                                val badgeBg = when (item.info.badge) {
                                                    "TTML" -> colors.primary.copy(alpha = 0.2f)
                                                    "QRC" -> colors.tertiary.copy(alpha = 0.2f)
                                                    else -> colors.secondary.copy(alpha = 0.15f)
                                                }
                                                val badgeFg = when (item.info.badge) {
                                                    "TTML" -> colors.primary
                                                    "QRC" -> colors.tertiary
                                                    else -> colors.secondary
                                                }
                                                Surface(shape = RoundedCornerShape(4.dp), color = badgeBg) {
                                                    Text(
                                                        item.info.badge,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = badgeFg,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                    )
                                                }
                                            }
                                        }
                                        Text(
                                            item.info.desc,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant,
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                        IconButton(
                                            onClick = { moveProvider(app, index, -1) },
                                            enabled = index > 0,
                                            modifier = Modifier.size(36.dp),
                                        ) {
                                            Symbol("keyboard_arrow_up", size = 22.dp)
                                        }
                                        IconButton(
                                            onClick = { moveProvider(app, index, 1) },
                                            enabled = index < currentList.lastIndex,
                                            modifier = Modifier.size(36.dp),
                                        ) {
                                            Symbol("keyboard_arrow_down", size = 22.dp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            3 -> {
                Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    SettingsCard("Аккаунт", "person") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Avatar(account?.displayName.orEmpty(), size = 48.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(account?.displayName.orEmpty(), style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    listOf(account?.login.orEmpty(), if (account?.hasPlus == true) "Плюс" else "без Плюса")
                                        .filter { it.isNotEmpty() }.joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                            FilledTonalButton(onClick = { confirmSignOut = true }) { Text("Выйти") }
                        }
                    }

                    SettingsCard("О программе", "info") {
                        SettingRow(
                            "YaMusic для Android",
                            "Неофициальный клиент Яндекс Музыки в стиле Material 3 Expressive. Шрифты: Google Sans (OFL), Material Symbols (Apache 2.0)",
                        )
                    }
                }
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Удалить всё скачанное?") },
            text = { Text("Файлы треков будут удалены с телефона, очередь скачивания — очищена.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    app.downloads.clear()
                }) { Text("Удалить") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Отмена") } },
        )
    }
    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text("Выйти из аккаунта?") },
            text = { Text("Токен будет удалён с этого телефона.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmSignOut = false
                    app.session.signOut()
                }) { Text("Выйти") }
            },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Отмена") } },
        )
    }
}

/** Группа настроек: заголовок секции со значком + карточка. */
@Composable
private fun SettingsCard(title: String, icon: String, rows: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.padding(start = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Symbol(icon, size = 20.dp, tint = colors.primary)
            Text(title, style = MaterialTheme.typography.titleMedium, color = colors.primary)
        }
        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), color = colors.surfaceContainerHigh) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(20.dp), content = rows)
        }
    }
}

/** Строка настройки: заголовок и пояснение слева, контрол справа; широкий контрол ([stacked]) — под подписью. */
@Composable
private fun SettingRow(
    title: String,
    description: String = "",
    stacked: Boolean = false,
    modifier: Modifier = Modifier,
    control: @Composable () -> Unit = {},
) {
    val label = @Composable {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (description.isNotEmpty()) {
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (stacked) {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            label()
            control()
        }
    } else {
        Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { label() }
            control()
        }
    }
}

@Composable
private fun Toggle(title: String, description: String, pref: Pref<Boolean>) {
    val on by pref.flow.collectAsStateWithLifecycle()
    SettingRow(title, description) { Switch(checked = on, onCheckedChange = { pref.value = it }) }
}

/** Выбор одного из вариантов сплошной кнопкой с перетекающей подсветкой; под ней — пояснение к выбранному. */
@Composable
private fun Choice(title: String, options: List<Triple<String, String, String>>, pref: Pref<String>) {
    val chosen by pref.flow.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        FlowChoice(options.map { it.first to it.second }, chosen, { pref.value = it })
        val hint = options.firstOrNull { it.first == chosen }?.third.orEmpty()
        if (hint.isNotEmpty()) {
            AnimatedContent(hint, transitionSpec = { fadeIn(tween(Motion.EffectsDefault)) togetherWith fadeOut(tween(Motion.EffectsFast)) }, label = "hint") {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Ползунок с шагами. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Steps(value: Float, range: ClosedFloatingPointRange<Float>, steps: Int, enabled: Boolean = true, onChange: (Float) -> Unit) {
    val slider = remember { SliderState(value = value, steps = steps, trackRange = range) }
    slider.value = value
    Slider(state = slider, onValueChange = onChange, enabled = enabled)
}

private data class LyricsProviderInfo(
    val id: String,
    val name: String,
    val desc: String,
    val badge: String,
)

private data class LyricsProviderUiItem(
    val info: LyricsProviderInfo,
    val enabled: Boolean,
)

private val ALL_LYRICS_PROVIDERS = listOf(
    LyricsProviderInfo("BetterLyrics", "BetterLyrics", "Apple Music (пословная синхронизация TTML)", "TTML"),
    LyricsProviderInfo("lrc.red", "lrc.red", "Apple Music (послоговая синхронизация по ISRC / названию)", "TTML / LRC"),
    LyricsProviderInfo("BiniLyrics", "BiniLyrics", "Apple Music по точному ISRC записи", "TTML / LRC"),
    LyricsProviderInfo("LyricsPlus", "LyricsPlus", "Зеркала сообщества (послоговая синхронизация)", "Слова"),
    LyricsProviderInfo("BetterLyrics Portato", "BetterLyrics Portato", "QQ Music караоке через BetterLyrics (пословная)", "QRC"),
    LyricsProviderInfo("Unison", "Unison", "Пользовательская база синхронизированных текстов", "TTML / LRC"),
    LyricsProviderInfo("LRCLIB", "LRCLIB", "Открытая база LRCLIB (построчная синхронизация)", "LRC"),
    LyricsProviderInfo("Musixmatch", "Musixmatch", "Крупнейшая мировая база текстов (построчно)", "Слова / LRC"),
    LyricsProviderInfo("KuGou", "KuGou", "KuGou Music (богатый азиатский и мировой каталог)", "LRC"),
    LyricsProviderInfo("NetEase", "NetEase", "NetEase Cloud Music (LRC построчно)", "Слова / LRC"),
    LyricsProviderInfo("QQ Music", "QQ Music", "Tencent QQ Music (LRC построчно)", "LRC"),
    LyricsProviderInfo("Deezer", "Deezer", "Deezer Music (LRC построчно)", "LRC"),
    LyricsProviderInfo("Яндекс", "Яндекс", "Яндекс Музыка (встроенная база)", "LRC"),
)

private fun getOrderedProviders(orderStr: String, enabledStr: String): List<LyricsProviderUiItem> {
    val orderList = orderStr.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    val enabledSet = enabledStr.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
    val map = ALL_LYRICS_PROVIDERS.associateBy { it.id.lowercase() }.toMutableMap()
    val res = mutableListOf<LyricsProviderUiItem>()
    for (id in orderList) {
        val key = id.lowercase()
        val provider = map.remove(key)
        if (provider != null) {
            res.add(LyricsProviderUiItem(provider, enabledSet.contains(key)))
        }
    }
    for (provider in ALL_LYRICS_PROVIDERS) {
        if (map.containsKey(provider.id.lowercase())) {
            res.add(LyricsProviderUiItem(provider, enabledSet.contains(provider.id.lowercase())))
        }
    }
    return res
}

private fun moveProvider(app: App, index: Int, direction: Int) {
    val settings = app.settings
    val list = getOrderedProviders(settings.lyricsProvidersOrder.value, settings.enabledLyricsProviders.value).toMutableList()
    val target = index + direction
    if (target < 0 || target >= list.size) return
    val item = list.removeAt(index)
    list.add(target, item)
    settings.lyricsProvidersOrder.value = list.joinToString(",") { it.info.id }
}

private fun toggleProvider(app: App, id: String, enabled: Boolean) {
    val settings = app.settings
    val currentEnabled = settings.enabledLyricsProviders.value
        .split(",")
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .toMutableList()
    val idx = currentEnabled.indexOfFirst { it.equals(id, ignoreCase = true) }
    if (enabled && idx == -1) {
        currentEnabled.add(id)
    } else if (!enabled && idx != -1) {
        currentEnabled.removeAt(idx)
    }
    settings.enabledLyricsProviders.value = currentEnabled.joinToString(",")
}

@Composable
private fun SpotifyCanvasSettingsCard(appSettings: io.github.yaskorinov.yamusic.data.Settings) {
    val colors = MaterialTheme.colorScheme
    val spDc by appSettings.spotifySpDc.flow.collectAsStateWithLifecycle()
    val connected = spDc.isNotBlank()
    var input by remember(spDc) { mutableStateOf(spDc) }
    val normalizedInput = remember(input) {
        input.trim()
            .removePrefix("sp_dc=")
            .substringBefore(";")
            .trim()
    }
    val hasChanges = normalizedInput != spDc

    SettingsCard("Spotify Canvas", "movie") {
        SettingRow(
            "Зарубежные видео-обложки",
            if (connected) "sp_dc сохранён — видеошоты для зарубежных треков загружаются из Spotify"
            else "Вставьте cookie sp_dc из open.spotify.com, чтобы загружать Canvas для зарубежных треков",
        )
        androidx.compose.material3.OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            label = { Text("sp_dc") },
            placeholder = { Text("Вставьте значение sp_dc") },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            androidx.compose.material3.Button(
                onClick = {
                    appSettings.spotifySpDc.value = normalizedInput
                    input = normalizedInput
                    CanvasResolver.clearCache()
                },
                enabled = hasChanges && normalizedInput.isNotEmpty(),
                modifier = Modifier.weight(1f),
            ) {
                Symbol("check", size = 18.dp)
                Spacer(Modifier.width(8.dp))
                Text("Сохранить")
            }
            if (connected) {
                TextButton(
                    onClick = {
                        appSettings.spotifySpDc.value = ""
                        input = ""
                        CanvasResolver.clearCache()
                    },
                ) {
                    Text("Очистить", color = colors.error)
                }
            }
        }
    }
}
