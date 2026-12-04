package com.sempr.production.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sempr.production.Screen
import com.sempr.production.ui.theme.FeatureStatus
import com.sempr.production.ui.theme.SemColors

private data class Module(
    val title: String,
    val subtitle: String,
    val status: FeatureStatus,
    val stage: String,
    val target: Screen? = null,
)

private val modules = listOf(
    Module("Cinema Camera", "Ручное видео и фото, HDR / HDR10+, мониторинг", FeatureStatus.FULL, "v0.2", Screen.CameraVideo),
    Module("Video Editor", "Таймлайн, обрезка, разделение, экспорт SDR/HDR", FeatureStatus.FULL, "v0.2", Screen.Editor),
    Module("Color", "Яркость, контраст, насыщенность, температура, LUT .cube", FeatureStatus.SOFTWARE, "v0.2", Screen.Color),
    Module("Device Capabilities", "Реальные возможности телефона", FeatureStatus.FULL, "v0.1", Screen.Capabilities),
    Module("Projects", "Сохранение проектов, автосохранение", FeatureStatus.PLANNED, "v0.3"),
    Module("Колёса, кривые, HSL, скопы", "10-бит цветовой конвейер на GPU", FeatureStatus.PLANNED, "Этап 2"),
    Module("HDR10+ Mastering", "Анализ сцен, динамические метаданные", FeatureStatus.PLANNED, "Этап 3"),
    Module("Lens Lab · Anamorphic · Film", "Оптика, анаморф, плёнка", FeatureStatus.PLANNED, "Этап 4"),
    Module("Photo · Motion · Audio Studio", "Фоторедактор, анимация, звук", FeatureStatus.PLANNED, "Этап 5"),
    Module("AI Studio", "Субтитры, сегментация, автомонтаж", FeatureStatus.PLANNED, "Этап 6"),
)

@Composable
fun HomeScreen(onOpen: (Screen) -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val context = LocalContext.current

    Box(Modifier.fillMaxSize().background(SemColors.Black)) {
        OrnamentField(
            Modifier
                .fillMaxWidth()
                .height(360.dp)
                .offset(x = 140.dp),
            alpha = 0.5f,
        )
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                when (tab) {
                    0 -> MainTab(onOpen)
                    else -> StudioTab(onOpen)
                }
            }
            BottomNav(
                selected = tab,
                onSelect = { tab = it },
                onPlus = { onOpen(Screen.Editor) },
                onCloud = {
                    Toast.makeText(context, "SemPR работает офлайн. Облако — по вашему разрешению, позже.", Toast.LENGTH_LONG).show()
                },
                onProfile = { onOpen(Screen.Capabilities) },
            )
        }
    }
}

@Composable
private fun MainTab(onOpen: (Screen) -> Unit) {
    val context = LocalContext.current
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp),
    ) {
        Spacer(Modifier.height(22.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            SemLogo(46.dp)
            Spacer(Modifier.size(12.dp))
            Column {
                Text("SemPR", color = SemColors.Cream, fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
                Text("Мобильная кино-студия · PRODUCTION", color = SemColors.Muted, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(26.dp))
        val soon = { name: String ->
            Toast.makeText(context, "$name — в разработке", Toast.LENGTH_SHORT).show()
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Tile("Камера", Icons.Outlined.PhotoCamera, Modifier.weight(1f), highlighted = true) { onOpen(Screen.CameraVideo) }
            Tile("Монтаж", Icons.Outlined.ContentCut, Modifier.weight(1f)) { onOpen(Screen.Editor) }
            Tile("Цвет", Icons.Outlined.Palette, Modifier.weight(1f)) { onOpen(Screen.Color) }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Tile("AI", Icons.Outlined.AutoAwesome, Modifier.weight(1f), dimmed = true) { soon("AI Studio") }
            Tile("Проекты", Icons.Outlined.Folder, Modifier.weight(1f), dimmed = true) { soon("Проекты") }
            Tile("Ресурсы", Icons.Outlined.Layers, Modifier.weight(1f), dimmed = true) { soon("Библиотека LUT и пресетов") }
        }
        Spacer(Modifier.height(22.dp))
        Text("Быстрые действия", color = SemColors.Muted, fontSize = 13.sp)
        Spacer(Modifier.height(10.dp))
        QuickRow(Icons.Outlined.Videocam, "Запись видео", "4K · HDR · ручные настройки") { onOpen(Screen.CameraVideo) }
        QuickRow(Icons.Outlined.PhotoCamera, "Сделать фото", "Максимальное разрешение JPEG") { onOpen(Screen.CameraPhoto) }
        QuickRow(Icons.Outlined.Movie, "Новый монтаж", "Импорт видео из галереи") { onOpen(Screen.Editor) }
        QuickRow(Icons.Outlined.Memory, "Возможности телефона", "Что реально доступно: HDR10+, 10 бит, кодеки") { onOpen(Screen.Capabilities) }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun StudioTab(onOpen: (Screen) -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Spacer(Modifier.height(18.dp))
        Text("Студия", color = SemColors.Cream, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Text("Все модули и их честный статус", color = SemColors.Muted, fontSize = 12.sp)
        Spacer(Modifier.height(4.dp))
        modules.forEach { m -> ModuleCard(m) { m.target?.let(onOpen) } }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun Tile(
    title: String,
    icon: ImageVector,
    modifier: Modifier,
    highlighted: Boolean = false,
    dimmed: Boolean = false,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    val bg = if (highlighted) {
        Brush.verticalGradient(listOf(SemColors.CopperBright.copy(alpha = 0.55f), SemColors.Copper))
    } else {
        Brush.verticalGradient(listOf(Color(0xFF2A2B26), SemColors.Graphite))
    }
    Column(
        modifier
            .height(96.dp)
            .background(bg, shape)
            .border(1.dp, if (highlighted) SemColors.CopperBright else SemColors.Line, shape)
            .clickable(onClick = onClick)
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = if (dimmed) SemColors.Muted else SemColors.Cream, modifier = Modifier.size(28.dp))
        Spacer(Modifier.height(8.dp))
        Text(title, color = if (dimmed) SemColors.Muted else SemColors.Cream, fontSize = 15.sp)
        if (dimmed) Text("скоро", color = SemColors.Muted, fontSize = 10.sp)
    }
}

@Composable
private fun QuickRow(icon: ImageVector, title: String, sub: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .background(SemColors.Graphite.copy(alpha = 0.92f), shape)
            .border(1.dp, SemColors.Line, shape)
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(36.dp).background(SemColors.DarkGray, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = SemColors.Gold, modifier = Modifier.size(20.dp)) }
        Spacer(Modifier.size(12.dp))
        Column {
            Text(title, color = SemColors.Cream, fontWeight = FontWeight.Medium)
            Text(sub, color = SemColors.Muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun ModuleCard(m: Module, onClick: () -> Unit) {
    val active = m.target != null
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .background(SemColors.Graphite.copy(alpha = 0.94f), shape)
            .border(1.dp, if (active) SemColors.Line else SemColors.DarkGray, shape)
            .clickable(enabled = active, onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(m.title, color = if (active) SemColors.Cream else SemColors.Muted, fontWeight = FontWeight.SemiBold)
            Text(m.subtitle, color = SemColors.Muted, fontSize = 12.sp)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(m.status.title, color = m.status.color, fontSize = 11.sp)
            Text(m.stage, color = SemColors.Muted, fontSize = 11.sp)
        }
    }
}

@Composable
private fun BottomNav(
    selected: Int,
    onSelect: (Int) -> Unit,
    onPlus: () -> Unit,
    onCloud: () -> Unit,
    onProfile: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Color(0xF0121310))
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NavItem(Icons.Outlined.Home, "Главная", selected == 0, Modifier.weight(1f)) { onSelect(0) }
        NavItem(Icons.Outlined.Movie, "Студия", selected == 1, Modifier.weight(1f)) { onSelect(1) }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(52.dp)
                    .background(Brush.verticalGradient(listOf(SemColors.Gold, SemColors.GoldDeep)), CircleShape)
                    .clickable(onClick = onPlus),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Outlined.Add, "Новый монтаж", tint = SemColors.Black, modifier = Modifier.size(28.dp)) }
        }
        NavItem(Icons.Outlined.CloudOff, "Облако", false, Modifier.weight(1f), onCloud)
        NavItem(Icons.Outlined.Person, "Профиль", false, Modifier.weight(1f), onProfile)
    }
}

@Composable
private fun NavItem(icon: ImageVector, label: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clickable(onClick = onClick).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, label, tint = if (active) SemColors.Gold else SemColors.Muted, modifier = Modifier.size(22.dp))
        Text(label, color = if (active) SemColors.Gold else SemColors.Muted, fontSize = 11.sp)
    }
}
