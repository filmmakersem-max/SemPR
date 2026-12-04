package com.sempr.production.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
    Module("Cinema Camera", "Ручное видео и фото, HDR, мониторинг", FeatureStatus.FULL, "v0.1", Screen.CameraVideo),
    Module("Device Capabilities", "Реальные возможности телефона", FeatureStatus.FULL, "v0.1", Screen.Capabilities),
    Module("Video Editor", "Таймлайн, обрезка, экспорт", FeatureStatus.PLANNED, "v0.2"),
    Module("Projects", "Проекты, автосохранение, импорт", FeatureStatus.PLANNED, "v0.2"),
    Module("Color Studio", "Кривые, колёса, HSL, скопы", FeatureStatus.PLANNED, "Этап 2"),
    Module("LUT & Preset Library", ".cube / .3dl, пресеты", FeatureStatus.PLANNED, "Этап 2"),
    Module("HDR10+ Mastering", "Динамические метаданные, тон-маппинг", FeatureStatus.PLANNED, "Этап 3"),
    Module("Lens Lab · Anamorphic · Film", "Оптика, анаморф, плёнка", FeatureStatus.PLANNED, "Этап 4"),
    Module("Photo Studio", "RAW, маски, ретушь", FeatureStatus.PLANNED, "Этап 5"),
    Module("Motion Studio", "Анимация и моушн-дизайн", FeatureStatus.PLANNED, "Этап 5"),
    Module("Audio Studio", "Микшер, EQ, шумоподавление", FeatureStatus.PLANNED, "Этап 5"),
    Module("AI Studio", "Субтитры, сегментация, автомонтаж", FeatureStatus.PLANNED, "Этап 6"),
)

@Composable
fun HomeScreen(onOpen: (Screen) -> Unit) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(SemColors.Black)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Spacer(Modifier.height(20.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(12.dp)
                        .background(SemColors.Red, CircleShape),
                )
                Spacer(Modifier.size(10.dp))
                Text("SemPR", color = SemColors.White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            }
            Text(
                "PRODUCTION · v0.1",
                color = SemColors.Muted,
                fontSize = 12.sp,
                letterSpacing = 3.sp,
            )
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                QuickAction("● Запись видео", SemColors.Red, Modifier.weight(1f)) { onOpen(Screen.CameraVideo) }
                QuickAction("◉ Фото", SemColors.Blue, Modifier.weight(1f)) { onOpen(Screen.CameraPhoto) }
            }
            Spacer(Modifier.height(8.dp))
            Text("Модули", color = SemColors.Muted, fontSize = 13.sp)
        }
        items(modules) { m -> ModuleCard(m) { m.target?.let(onOpen) } }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun QuickAction(text: String, color: Color, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .background(color.copy(alpha = 0.16f), shape)
            .border(1.dp, color, shape)
            .clickable(onClick = onClick)
            .padding(vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = SemColors.White, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ModuleCard(m: Module, onClick: () -> Unit) {
    val active = m.target != null
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(SemColors.Graphite, shape)
            .border(1.dp, if (active) SemColors.Line else SemColors.DarkGray, shape)
            .clickable(enabled = active, onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                m.title,
                color = if (active) SemColors.White else SemColors.Muted,
                fontWeight = FontWeight.SemiBold,
            )
            Text(m.subtitle, color = SemColors.Muted, fontSize = 12.sp)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(m.status.title, color = m.status.color, fontSize = 11.sp)
            Text(m.stage, color = SemColors.Muted, fontSize = 11.sp)
        }
    }
}
