package dev.localmind.ui.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.localmind.ui.common.Divider
import dev.localmind.ui.common.LMCard
import dev.localmind.ui.common.PrimaryButton
import dev.localmind.ui.common.SecondaryButton
import dev.localmind.ui.theme.LM

/**
 * First run. Light mode in the mockup, but the app follows the system theme —
 * the same tokens, inverted.
 */
@Composable
fun OnboardingScreen(
    hasFolder: Boolean,
    onPickFolder: () -> Unit,
    onDownloadModel: () -> Unit,
    onStart: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
    ) {
        Spacer(Modifier.height(28.dp))
        Text("Coding agent.", style = LM.type.title, color = LM.colors.text)
        Text("Apne phone mein.", style = LM.type.title, color = LM.colors.signal)
        Spacer(Modifier.height(12.dp))
        Text(
            "Qwen3.5-2B, Q4_K_M, 1.2 GB. Your code never leaves the phone.",
            style = LM.type.body,
            color = LM.colors.text2,
        )

        Spacer(Modifier.height(26.dp))
        LMCard {
            Column {
                FeatureRow("Project", "tree, search, symbols, Git status")
                FeatureRow("Patch", "diff pehle, likhna baad mein")
                FeatureRow("Jobs", "build aur test, asli exit code")
                FeatureRow("Browser", "research, alag se automation")
            }
        }

        Spacer(Modifier.height(22.dp))
        Divider()
        Spacer(Modifier.height(22.dp))

        Step(
            index = "01",
            title = "Choose a folder",
            body = "LocalMind can read, search and edit inside that folder. Nothing outside it is reachable.",
            done = hasFolder,
            action = "Choose folder",
            onAction = onPickFolder,
        )
        Spacer(Modifier.height(16.dp))
        Step(
            index = "02",
            title = "Download model",
            body = "Qwen3.5-2B Q4_K_M, ~1.3 GB. Checksum verify hota hai, phir offline.",
            done = false,
            action = "Models kholo",
            onAction = onDownloadModel,
        )

        Spacer(Modifier.height(26.dp))
        PrimaryButton("Get started", modifier = Modifier.fillMaxWidth(), onClick = onStart)
        Spacer(Modifier.height(10.dp))
        Text(
            "Permissions kabhi bhi band kar sakte ho.",
            style = LM.type.caption,
            color = LM.colors.text3,
        )
    }
}

@Composable
private fun FeatureRow(title: String, body: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(5.dp)
                .clip(CircleShape)
                .background(LM.colors.signal),
        )
        Spacer(Modifier.size(10.dp))
        Text(title, style = LM.type.body, color = LM.colors.text)
        Spacer(Modifier.size(6.dp))
        Text(body, style = LM.type.body, color = LM.colors.text3)
    }
}

@Composable
private fun Step(
    index: String,
    title: String,
    body: String,
    done: Boolean,
    action: String,
    onAction: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
            .border(1.dp, LM.colors.line, androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(index, style = LM.type.caption, color = LM.colors.text3)
        Column(Modifier.weight(1f)) {
            Text(title, style = LM.type.heading, color = LM.colors.text)
            Text(body, style = LM.type.caption, color = LM.colors.text2)
            Spacer(Modifier.height(10.dp))
            if (done) {
                Text("done", style = LM.type.caption, color = LM.colors.signal)
            } else {
                SecondaryButton(action, onClick = onAction)
            }
        }
    }
}
