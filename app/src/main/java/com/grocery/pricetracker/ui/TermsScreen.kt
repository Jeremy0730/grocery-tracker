package com.grocery.pricetracker.ui

import androidx.activity.compose.BackHandler
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.grocery.pricetracker.LocaleHelper
import com.grocery.pricetracker.R
import kotlinx.coroutines.delay

private data class TermSection(val title: Int, val body: Int)

private val sections = listOf(
    TermSection(R.string.terms_s1_title, R.string.terms_s1_body),
    TermSection(R.string.terms_s2_title, R.string.terms_s2_body),
    TermSection(R.string.terms_s3_title, R.string.terms_s3_body),
    TermSection(R.string.terms_s4_title, R.string.terms_s4_body),
    TermSection(R.string.terms_s5_title, R.string.terms_s5_body),
    TermSection(R.string.terms_s6_title, R.string.terms_s6_body),
)

@Composable
fun TermsScreen(onAccept: () -> Unit, onDecline: () -> Unit) {
    BackHandler(onBack = onDecline)
    var deadline by rememberSaveable { mutableLongStateOf(0L) }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) {
        if (deadline == 0L) deadline = SystemClock.elapsedRealtime() + 30_000L
        while (true) {
            now = SystemClock.elapsedRealtime()
            if (deadline != 0L && now >= deadline) break
            delay(200)
        }
    }
    val secondsLeft = if (deadline == 0L) 30 else ((deadline - now + 999) / 1000).toInt().coerceAtLeast(0)
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        GradientHeader(
            title = stringResource(R.string.terms_title),
            subtitle = stringResource(R.string.terms_subtitle),
            actions = { LanguageToggle() },
        )
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            sections.forEach { section ->
                SectionCard(title = stringResource(section.title)) {
                    Text(
                        stringResource(section.body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            Text(
                stringResource(R.string.terms_footer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            )
            Spacer(Modifier.height(4.dp))
        }
        Surface(tonalElevation = 3.dp, shadowElevation = 8.dp) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onAccept,
                    enabled = secondsLeft == 0,
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                ) {
                    Text(
                        if (secondsLeft == 0) stringResource(R.string.terms_accept)
                        else stringResource(R.string.terms_accept_wait, secondsLeft),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                OutlinedButton(onClick = onDecline, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                    Text(stringResource(R.string.terms_decline))
                }
            }
        }
    }
}

@Composable
private fun LanguageToggle() {
    val context = LocalContext.current
    val chinese = LocalConfiguration.current.locales[0].language == "zh"
    Row(
        Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White.copy(alpha = 0.16f))
            .clickable {
                LocaleHelper.set(context, if (chinese) "en" else "zh-CN")
            }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (chinese) stringResource(R.string.language_en) else stringResource(R.string.language_zh),
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}
