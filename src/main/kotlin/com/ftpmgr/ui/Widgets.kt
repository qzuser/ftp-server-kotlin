package com.ftpmgr.ui
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.background

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.Button
import com.moriafly.salt.ui.ButtonAppearance
import com.moriafly.salt.ui.ButtonIntent
import com.moriafly.salt.ui.Card
import com.moriafly.salt.ui.ControlSize
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Switcher
import com.moriafly.salt.ui.Text
import com.moriafly.salt.ui.UnstableSaltUiApi

/** 语义色板：委托 SaltUI 主题，天然支持明暗双主题 */
object T {
    @OptIn(UnstableSaltUiApi::class)
    @Composable
    fun c(key: String): Color = when (key) {
        "bg" -> SaltTheme.colors.background
        "surface" -> SaltTheme.colors.subBackground
        "text" -> SaltTheme.colors.text
        "subText" -> SaltTheme.colors.subText
        "stroke" -> SaltTheme.colors.stroke
        "highlight" -> SaltTheme.colors.highlight
        "onHighlight" -> SaltTheme.colors.onHighlight
        "success" -> SaltTheme.colors.success
        "warning" -> SaltTheme.colors.warning
        "error" -> SaltTheme.colors.error
        "popup" -> SaltTheme.colors.popup
        else -> SaltTheme.colors.text
    }
}

@OptIn(UnstableSaltUiApi::class)
@Composable
fun TitleText(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier = modifier, style = SaltTheme.textStyles.largeTitle, color = T.c("text"))

@OptIn(UnstableSaltUiApi::class)
@Composable
fun SubText(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier = modifier, style = SaltTheme.textStyles.sub, color = T.c("subText"))

@OptIn(UnstableSaltUiApi::class)
@Composable
fun SectionCard(title: String, subtitle: String = "", content: @Composable ColumnScope.() -> Unit) {
    Card(modifier = Modifier.fillMaxWidth(), color = T.c("surface")) {
        Column(Modifier.fillMaxWidth().padding(18.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, color = T.c("text"), fontSize = 15.sp)
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                SubText(subtitle)
            }
            Spacer(Modifier.height(14.dp))
            content()
        }
    }
}

@OptIn(UnstableSaltUiApi::class)
@Composable
fun AppButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true,
    appearance: ButtonAppearance = ButtonAppearance.Filled,
    intent: ButtonIntent = ButtonIntent.Normal,
    icon: ImageVector? = null
) {
    Button(
        onClick = onClick, text = text, modifier = modifier, enabled = enabled,
        appearance = appearance, intent = intent, size = ControlSize.Regular,
        leadingIcon = icon?.let { { Icon(it, contentDescription = null, modifier = Modifier.size(16.dp)) } }
    )
}

@Composable
fun CircleIconButton(icon: ImageVector, desc: String, onClick: () -> Unit, enabled: Boolean = true) {
    Box(
        Modifier.size(36.dp).clip(CircleShape).background(T.c("surface"))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, desc, tint = if (enabled) T.c("text") else T.c("subText"), modifier = Modifier.size(18.dp))
    }
}

@OptIn(UnstableSaltUiApi::class)
@Composable
fun StatusPill(text: String, color: Color, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.13f))
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Text(text, style = SaltTheme.textStyles.sub, color = color, fontWeight = FontWeight.Medium)
    }
}

@OptIn(UnstableSaltUiApi::class)
@Composable
fun PageHeader(
    title: String, subtitle: String,
    darkTheme: Boolean, onToggleTheme: () -> Unit,
    actions: (@Composable RowScope.() -> Unit)? = null
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            TitleText(title)
            Spacer(Modifier.height(4.dp))
            SubText(subtitle)
        }
        actions?.invoke(this)
        Spacer(Modifier.width(8.dp))
        CircleIconButton(
            if (darkTheme) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
            "切换主题", onToggleTheme
        )
    }
}

@Composable
fun Divider(modifier: Modifier = Modifier) =
    Box(modifier.fillMaxWidth().height(1.dp).background(T.c("stroke")))

@Composable
fun CheckBox(checked: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(20.dp).clip(RoundedCornerShape(6.dp))
            .background(if (checked) T.c("highlight") else Color.Transparent)
            .border(2.dp, if (checked) T.c("highlight") else T.c("stroke"), RoundedCornerShape(6.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (checked) Icon(
            androidx.compose.material.icons.Icons.Outlined.Check, null,
            Modifier.size(14.dp), tint = T.c("onHighlight")
        )
    }
}

@OptIn(UnstableSaltUiApi::class)
@Composable
fun FormField(
    value: String, onValueChange: (String) -> Unit, label: String,
    modifier: Modifier = Modifier, singleLine: Boolean = true, password: Boolean = false
) {
    val shape = RoundedCornerShape(10.dp)
    Column(modifier) {
        SubText(label)
        Spacer(Modifier.height(5.dp))
        BasicTextField(
            value = if (password) "•".repeat(value.length) else value,
            onValueChange = { shown ->
                if (!password) onValueChange(shown)
                else {
                    // 掩码模式下只接受删除/追加，按显示长度回推真实值
                    onValueChange(if (shown.length < value.length) value.drop(value.length - shown.length)
                                  else value + shown.drop(value.length))
                }
            },
            modifier = Modifier.fillMaxWidth().clip(shape)
                .background(T.c("surface")).border(1.dp, T.c("stroke"), shape),
            singleLine = singleLine,
            textStyle = SaltTheme.textStyles.main.copy(color = T.c("text")),
            cursorBrush = SolidColor(T.c("highlight")),
            decorationBox = { inner ->
                Box(Modifier.fillMaxWidth().height(if (singleLine) 44.dp else 100.dp)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                    contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart) {
                    if (value.isBlank()) SubText(label)
                    inner()
                }
            }
        )
    }
}

@OptIn(UnstableSaltUiApi::class)
@Composable
fun AppSwitch(checked: Boolean, onChange: (Boolean) -> Unit) =
    Switcher(state = checked, onChange = onChange)
