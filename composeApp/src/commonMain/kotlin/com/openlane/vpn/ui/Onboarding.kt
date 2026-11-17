package com.openlane.vpn.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

private data class Page(val icon: ImageVector, val colors: List<Color>, val title: String, val body: String)

private val pages = listOf(
    Page(Icons.Rounded.Shield, listOf(Color(0xFF6D6EF8), Color(0xFF3F3CD6)), "Private by default",
        "Openlane encrypts the traffic between your phone and our servers, so public Wi-Fi stays private."),
    Page(Icons.Rounded.Public, listOf(Color(0xFF22D3A6), Color(0xFF0E9F7E)), "Servers around the world",
        "Pick a country, or let Openlane find the fastest server using live latency."),
    Page(Icons.Rounded.Bolt, listOf(Color(0xFFFFB547), Color(0xFFF07A2D)), "One tap and you're on",
        "When you connect, your phone will ask once to allow a VPN. You can turn it off any time."),
)

@Composable
fun Onboarding(finish: () -> Unit) {
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    val last = pager.currentPage == pages.lastIndex

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding().padding(24.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = finish) { Text("Skip", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        HorizontalPager(pager, Modifier.weight(1f)) { i ->
            val p = pages[i]
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Box(Modifier.size(220.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(220.dp).clip(CircleShape).background(p.colors[0].copy(alpha = 0.08f)))
                    Box(Modifier.size(164.dp).clip(CircleShape).background(p.colors[0].copy(alpha = 0.14f)))
                    Box(
                        Modifier.size(108.dp).clip(RoundedCornerShape(34.dp)).background(Brush.linearGradient(p.colors)),
                        contentAlignment = Alignment.Center,
                    ) { Icon(p.icon, null, tint = Color.White, modifier = Modifier.size(52.dp)) }
                }
                Spacer(Modifier.height(44.dp))
                Text(p.title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                Text(
                    p.body, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp),
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 20.dp), horizontalArrangement = Arrangement.Center) {
            repeat(pages.size) { i ->
                val on = i == pager.currentPage
                val w by animateDpAsState(if (on) 22.dp else 8.dp, label = "dot")
                val c by animateColorAsState(if (on) MaterialTheme.colorScheme.primary else LocalExtra.current.ringIdle, label = "dotc")
                Box(Modifier.padding(horizontal = 4.dp).height(8.dp).width(w).clip(CircleShape).background(c))
            }
        }
        Button(
            onClick = { if (last) finish() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
            modifier = Modifier.fillMaxWidth().height(56.dp),
            shape = RoundedCornerShape(18.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
        ) { Text(if (last) "Get started" else "Continue", style = MaterialTheme.typography.titleMedium) }
    }
}
