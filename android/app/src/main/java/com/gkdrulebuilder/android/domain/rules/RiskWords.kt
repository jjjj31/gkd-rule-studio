package com.gkdrulebuilder.android.domain.rules

object RiskWords {
    val GENERIC_ACTION_TEXT: List<String> = listOf(
        "关闭",
        "取消",
        "确定",
        "知道了",
        "我知道了",
        "以后再说",
        "暂不",
        "否",
        "不了",
        "跳过",
    )

    val NEGATIVE_ACTION_TEXT: List<String> = listOf(
        "关闭",
        "取消",
        "以后再说",
        "暂不",
        "否",
        "不了",
        "暂不开启",
        "下次再说",
    )

    val POSITIVE_CTA_TEXT: List<String> = listOf(
        "允许",
        "立即升级",
        "立即更新",
        "更新",
        "升级",
        "开启",
        "去开启",
        "好评",
        "立即体验",
        "同意",
    )

    val DANGEROUS_CLICK_WORDS: List<String> = listOf(
        "下载",
        "安装",
        "打开",
        "查看详情",
        "浏览",
        "去看看",
        "去微信看看",
        "立即下载",
        "立即打开",
        "去逛逛",
        "了解更多",
        "跳转",
        "第三方应用",
        "软件商店",
        "福利",
        "领取",
        "购买",
        "会员",
        "开通",
        "广告热区",
        "hotarea",
        "splashhotarea",
        "ptgsplashhotarea",
        "nativead",
        "ksad_container",
        "ad_area",
    )

    val CONTEXT_HINT_WORDS: List<String> = listOf(
        "权限",
        "通知",
        "定位",
        "更新",
        "升级",
        "温馨提示",
        "提示",
        "公告",
        "广告",
        "青少年",
        "评分",
        "评价",
    )

    val NEGATIVE_ACTION_VARIANT_GROUPS: List<List<String>> = listOf(
        listOf("否", "暂不", "不了", "拒绝"),
        listOf("以后再说", "下次再说", "稍后", "以后"),
        listOf("暂不开启", "暂不开启通知", "暂不允许"),
    )
}
