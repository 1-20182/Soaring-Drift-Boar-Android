package com.melodyflow.app.glass.liquid

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.melodyflow.app.glass.GlassTokens

/**
 * 版本漂检测闸门:新安装 / 版本更新后自动弹一次,引导用户跑一遍渲染能力检测(可跳过)。
 *
 * 为什么要有它:同一份 APK 在不同机型上差异极大,写死一套画质没有意义。
 * 让用户在版本更新后点一次,把这台机的能力结论固化下来,
 * 后续所有浮动层的渲染路径都基于该结论,不再每次现场猜测。
 *
 * 用法(挂在 Activity 根节点):
 * ```
 * GlassCapabilityGate(context = this, versionCode = BuildConfig.VERSION_CODE)
 * ```
 */
@Composable
fun GlassCapabilityGate(
    context: Context,
    versionCode: Int,
    modifier: Modifier = Modifier
) {
    // 每个版本只打扰一次
    var showDialog by remember(versionCode) {
        mutableStateOf(DeviceCapability.needsDetection(context, versionCode))
    }
    if (!showDialog) return

    var result by remember { mutableStateOf<GlassTier?>(null) }
    val tier = result

    Dialog(onDismissRequest = {
        // 返回键等同于「跳过」,不再打扰
        DeviceCapability.skipDetection(context, versionCode)
        showDialog = false
    }) {
        // V25：原 KTGlassSurface 过于透明，弹窗与底部内容"重叠"观感——改近实心白卡保证可读性
        Column(
            modifier = modifier
                .fillMaxWidth()
                .background(
                    GlassTokens.SurfaceSolid,
                    RoundedCornerShape(LiquidGlassTokens.FloatRadius)
                )
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Text(
                text = "检测到新版本",
                style = GlassTokens.Type.Title1,
                color = GlassTokens.Ink
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (tier == null) {
                    "建议运行一次渲染能力检测(毫秒级)。系统据此为这台设备选择最合适的玻璃画质。"
                } else {
                    "检测完成:${tier.label}。可在 设置 → 外观 中随时调整。"
                },
                fontSize = GlassTokens.Type.Body.fontSize,
                lineHeight = GlassTokens.Leading.Body,
                color = GlassTokens.InkSub
            )
            Spacer(Modifier.height(16.dp))
            GateActions(
                detected = tier != null,
                onDetect = { result = DeviceCapability.runDetection(context, versionCode) },
                onClose = {
                    if (result == null) DeviceCapability.skipDetection(context, versionCode)
                    showDialog = false
                }
            )
        }
    }
}

@Composable
private fun GateActions(
    detected: Boolean,
    onDetect: () -> Unit,
    onClose: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start
    ) {
        TextButton(onClick = onClose) {
            Text(
                text = if (detected) "知道了" else "跳过",
                color = GlassTokens.InkSub,
                fontSize = GlassTokens.Type.Body.fontSize
            )
        }
        Spacer(Modifier.weight(1f))
        Button(
            onClick = if (detected) onClose else onDetect,
            shape = RoundedCornerShape(LiquidGlassTokens.nested(LiquidGlassTokens.FloatRadius)),
            colors = ButtonDefaults.buttonColors(containerColor = GlassTokens.Brand)
        ) {
            Text(
                text = if (detected) "完成" else "开始检测",
                color = GlassTokens.OnBrand,
                fontSize = GlassTokens.Type.Body.fontSize
            )
        }
    }
}
