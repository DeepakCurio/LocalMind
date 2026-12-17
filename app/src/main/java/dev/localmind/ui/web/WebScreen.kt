package dev.localmind.ui.web

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.localmind.ui.common.Divider
import dev.localmind.ui.common.EmptyState
import dev.localmind.ui.common.LMCard
import dev.localmind.ui.common.PrimaryButton
import dev.localmind.ui.common.ScreenTitle
import dev.localmind.ui.theme.LM

@Composable
fun WebScreen(
    state: WebUiState,
    onUrlChange: (String) -> Unit,
    onOpen: () -> Unit,
    onAddToChat: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        ScreenTitle(
            title = "Browser",
            subtitle = if (state.networkAllowed) "Search and read, then add to chat" else "Internet is off",
        )
        Divider()

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(11.dp))
                    .border(1.dp, LM.colors.line2, RoundedCornerShape(11.dp))
                    .background(LM.colors.surface)
                    .padding(horizontal = 12.dp, vertical = 12.dp),
            ) {
                if (state.url.isEmpty()) {
                    Text("cbic.gov.in/gst-rates", style = LM.type.body, color = LM.colors.text3)
                }
                BasicTextField(
                    value = state.url,
                    onValueChange = onUrlChange,
                    singleLine = true,
                    textStyle = LM.type.body.copy(color = LM.colors.text),
                    cursorBrush = SolidColor(LM.colors.signal),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(8.dp))
            PrimaryButton(
                text = if (state.loading) "…" else "Go",
                modifier = Modifier.padding(start = 8.dp),
                enabled = state.networkAllowed && !state.loading,
                onClick = onOpen,
            )
        }

        when {
            !state.networkAllowed -> EmptyState(
                title = "Internet access is off",
                body = "LocalMind works offline by default. Turn on internet access in Settings " +
                    "to search and read pages.",
            )

            state.loadedUrl == null -> EmptyState(
                title = "Read a page, keep the words",
                body = "LocalMind fetches the page, strips the navigation and ads, and hands the " +
                    "article to the model. You can add it to the chat when it looks right.",
            )

            else -> Column(
                Modifier
                    .weight(1f)
                    .padding(horizontal = 20.dp),
            ) {
                LMCard {
                    Column {
                        Text(
                            state.articleTitle.ifBlank { state.loadedUrl ?: "" },
                            style = LM.type.heading,
                            color = LM.colors.text,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${state.wordCount} words extracted",
                            style = LM.type.caption,
                            color = LM.colors.text3,
                        )
                        Spacer(Modifier.height(10.dp))
                        PrimaryButton("Chat mein jodo", onClick = onAddToChat)
                    }
                }
                Spacer(Modifier.height(10.dp))
                InAppPage(state.loadedUrl ?: "", Modifier.weight(1f))
            }
        }

        (state.message ?: state.error)?.let { message ->
            Text(
                message,
                style = LM.type.caption,
                color = if (state.error != null) LM.colors.danger else LM.colors.text2,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun InAppPage(url: String, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { context ->
            WebView(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                settings.javaScriptEnabled = false
                webViewClient = WebViewClient()
                loadUrl(url)
            }
        },
        update = { view ->
            if (view.url != url) view.loadUrl(url)
        },
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, LM.colors.line, RoundedCornerShape(12.dp)),
    )
}
