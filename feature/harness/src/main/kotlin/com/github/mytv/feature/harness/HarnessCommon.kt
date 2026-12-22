package com.github.mytv.feature.harness

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.mytv.core.designsystem.LauncherCard
import com.github.mytv.core.designsystem.LauncherCardFocused
import com.github.mytv.core.designsystem.LauncherScrim
import com.github.mytv.core.designsystem.launcherFocusRing
import com.github.mytv.core.tvfocus.TvFocusable
import com.github.mytv.core.designsystem.R as DsR

internal val HarnessBackground = Color(0xFF0D1119)
internal val HarnessPanel = Color(0xFF171B23)
internal val HarnessField = Color(0xFF1D242F)
internal val HarnessInk = Color(0xFFE5E9F1)
internal val HarnessMuted = Color(0xFFAAB2C1)
internal val HarnessLight = Color(0xFFDCE8FF)
internal val HarnessLightInk = Color(0xFF14294C)

@Composable
internal fun HarnessButton(
    tag: String,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = true,
    enabled: Boolean = true,
) {
    TvFocusable(tag = tag, enabled = enabled, scaleOnFocus = 1.02f, shape = RoundedCornerShape(16.dp), onClick = onClick, modifier = modifier) { focused ->
        Box(
            modifier = Modifier
                .heightIn(min = 36.dp)
                .launcherFocusRing(focused, RoundedCornerShape(16.dp))
                .clip(RoundedCornerShape(16.dp))
                .background(if (focused) HarnessLight else if (primary) HarnessLight.copy(alpha = 0.88f) else HarnessField)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, color = if (focused || primary) HarnessLightInk else HarnessInk, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun HarnessValueRow(
    tag: String,
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TvFocusable(tag = tag, scaleOnFocus = 1.01f, shape = RoundedCornerShape(12.dp), onClick = onClick, modifier = modifier) { focused ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .launcherFocusRing(focused, RoundedCornerShape(12.dp))
                .clip(RoundedCornerShape(12.dp))
                .background(if (focused) HarnessLight else HarnessField)
                .padding(horizontal = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, color = if (focused) HarnessLightInk else HarnessMuted, fontSize = 12.sp)
            Spacer(Modifier.width(18.dp))
            Text(value, color = if (focused) HarnessLightInk else HarnessInk, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun HarnessTitle(title: String, modifier: Modifier = Modifier) {
    Text(title, color = HarnessInk, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, modifier = modifier)
}

@Composable
fun HarnessTextEditor(
    title: String,
    initialValue: String,
    secret: Boolean,
    submitLabel: String = "",
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var value by remember { mutableStateOf(initialValue) }
    val requester = remember { FocusRequester() }
    Box(
        modifier = Modifier.fillMaxSize().background(LauncherScrim).pointerInput(Unit) { detectTapGestures { onDismiss() } },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.width(620.dp).clip(RoundedCornerShape(22.dp)).background(HarnessPanel)
                .pointerInput(Unit) { detectTapGestures { } }.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(title, color = HarnessInk, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            BasicTextField(
                value = value,
                onValueChange = { value = it.take(32 * 1024) },
                singleLine = false,
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                textStyle = TextStyle(color = HarnessInk, fontSize = 17.sp, lineHeight = 24.sp),
                modifier = Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(14.dp)).background(HarnessField)
                    .padding(14.dp).focusRequester(requester),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HarnessButton("harness:editor_submit", submitLabel.ifEmpty { stringResource(R.string.harness_send) }, { onSubmit(value) })
                HarnessButton("harness:editor_cancel", stringResource(DsR.string.cancel), onDismiss, primary = false)
            }
        }
    }
    LaunchedEffect(Unit) { requester.requestFocus() }
}
