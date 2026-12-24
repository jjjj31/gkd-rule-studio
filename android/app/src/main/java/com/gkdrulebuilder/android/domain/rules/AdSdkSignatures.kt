package com.gkdrulebuilder.android.domain.rules

import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshotNode

data class AdSdkSignature(
    val id: String,
    val label: String,
    val packagePrefixes: List<String>,
    val containerSignals: List<String>,
    val skipSignals: List<String>,
)

data class AdSdkSkipMatch(
    val sdk: AdSdkSignature,
    val signal: String,
)

val AD_SDK_SIGNATURES: List<AdSdkSignature> = listOf(
    AdSdkSignature(
        id = "pangle",
        label = "穿山甲",
        packagePrefixes = listOf("com.byted.pangle", "com.bytedance.sdk.openadsdk"),
        containerSignals = listOf("tt_splash", "tt_ad", "tt_native"),
        skipSignals = listOf(
            "tt_splash_skip_btn",
            "tt_splash_skip_view",
            "tt_splash_skip_frame",
            "tt_skip_btn",
        ),
    ),
    AdSdkSignature(
        id = "kwad",
        label = "快手",
        packagePrefixes = listOf("com.kwad.sdk", "com.kwad"),
        containerSignals = listOf("ksad_container", "ksad_splash"),
        skipSignals = listOf("ksad_skip", "ksad_splash_skip"),
    ),
    AdSdkSignature(
        id = "sigmob",
        label = "Sigmob",
        packagePrefixes = listOf("com.sigmob.sdk"),
        containerSignals = listOf("sigmob_ad", "ad_area"),
        skipSignals = listOf("sigmob_close"),
    ),
    AdSdkSignature(
        id = "gdt",
        label = "优量汇",
        packagePrefixes = listOf("com.qq.e"),
        containerSignals = listOf("ptgadvertlayout", "hotarea", "splashhotarea"),
        skipSignals = emptyList(),
    ),
    AdSdkSignature(
        id = "jd",
        label = "京媒",
        packagePrefixes = listOf("com.jd.ad.sdk"),
        containerSignals = listOf("jad_"),
        skipSignals = emptyList(),
    ),
    AdSdkSignature(
        id = "mbridge",
        label = "Mintegral",
        packagePrefixes = listOf("com.mbridge.msdk"),
        containerSignals = listOf("mbridge_"),
        skipSignals = emptyList(),
    ),
    AdSdkSignature(
        id = "tobid",
        label = "ToBid",
        packagePrefixes = listOf("com.windmill.sdk"),
        containerSignals = listOf("tobid_splash", "tobid_interstitial"),
        skipSignals = listOf("tobid_splash_skip_ll", "tobid_interstitial_skip_ll"),
    ),
    AdSdkSignature(
        id = "meishu",
        label = "美数",
        packagePrefixes = emptyList(),
        containerSignals = listOf("ms_splash", "ms_shake", "ms_img_meishu"),
        skipSignals = listOf("ms_skipview"),
    ),
)

private fun toLower(value: String?): String = value?.lowercase().orEmpty()

private fun nodeIdentifiers(node: NormalizedSnapshotNode): String =
    listOf(node.attr.id, node.attr.vid, node.attr.name).joinToString(" ") { toLower(it) }

fun detectAdSdkForNode(node: NormalizedSnapshotNode): AdSdkSignature? {
    val value = nodeIdentifiers(node)
    return AD_SDK_SIGNATURES.firstOrNull { sdk ->
        (sdk.packagePrefixes + sdk.containerSignals + sdk.skipSignals).any { token ->
            value.contains(token)
        }
    }
}

fun detectAdSdkInSnapshot(snapshot: NormalizedSnapshot): AdSdkSignature? {
    for (node in snapshot.nodes) {
        val sdk = detectAdSdkForNode(node)
        if (sdk != null) return sdk
    }
    return null
}

fun matchAdSdkSkipSignal(node: NormalizedSnapshotNode): AdSdkSkipMatch? {
    val value = listOf(
        node.attr.id,
        node.attr.vid,
        node.attr.name,
        node.attr.text,
        node.attr.desc,
    ).joinToString(" ") { toLower(it) }

    for (sdk in AD_SDK_SIGNATURES) {
        val signal = sdk.skipSignals.firstOrNull { value.contains(it) }
        if (signal != null) return AdSdkSkipMatch(sdk, signal)
    }
    return null
}
