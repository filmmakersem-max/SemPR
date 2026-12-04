package com.sempr.production.capabilities

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sempr.production.ui.TopBar
import com.sempr.production.ui.theme.SemColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun CapabilitiesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var sections by remember { mutableStateOf<List<CapSection>?>(null) }
    LaunchedEffect(Unit) {
        sections = withContext(Dispatchers.Default) { DeviceScanner.scan(context.applicationContext) }
    }

    Column(Modifier.fillMaxSize().background(SemColors.Black)) {
        TopBar("Device Capabilities", onBack) {
            Text(
                "Копировать",
                color = SemColors.Blue,
                fontSize = 14.sp,
                modifier = Modifier
                    .clickable {
                        val s = sections ?: return@clickable
                        val cb = context.getSystemService(ClipboardManager::class.java)
                        cb.setPrimaryClip(ClipData.newPlainText("SemPR", DeviceScanner.toText(s)))
                        Toast.makeText(context, "Отчёт скопирован", Toast.LENGTH_SHORT).show()
                    }
                    .padding(8.dp),
            )
        }
        val list = sections
        if (list == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(list) { s -> SectionCard(s) }
                item { Box(Modifier.padding(12.dp)) }
            }
        }
    }
}

@Composable
private fun SectionCard(s: CapSection) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(SemColors.Graphite, RoundedCornerShape(12.dp))
            .padding(12.dp),
    ) {
        Text(s.title, color = SemColors.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        for (r in s.rows) {
            Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Text(r.label, color = SemColors.Muted, fontSize = 12.sp, modifier = Modifier.weight(0.42f))
                Column(Modifier.weight(0.58f)) {
                    Text(r.value, color = SemColors.White, fontSize = 12.sp)
                    r.status?.let { Text(it.title, color = it.color, fontSize = 10.sp) }
                }
            }
        }
    }
}
