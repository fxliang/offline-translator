package org.offlinetranslator

private val commonLanguages = listOf(
    "简体中文", "繁体中文", "英语", "日语", "韩语", "法语", "德语", "西班牙语", "葡萄牙语", "意大利语",
    "俄语", "阿拉伯语", "印地语", "泰语", "越南语", "印尼语", "马来语", "菲律宾语", "土耳其语", "荷兰语",
    "波兰语", "乌克兰语", "捷克语", "希腊语", "希伯来语", "波斯语", "乌尔都语", "孟加拉语", "泰米尔语", "泰卢固语",
    "马拉地语", "古吉拉特语", "旁遮普语", "卡纳达语", "马拉雅拉姆语", "缅甸语", "高棉语", "老挝语", "尼泊尔语", "僧伽罗语",
    "斯瓦希里语", "罗马尼亚语", "匈牙利语", "瑞典语", "芬兰语", "丹麦语", "挪威语", "冰岛语", "爱尔兰语", "威尔士语",
    "塞尔维亚语", "保加利亚语", "克罗地亚语", "斯洛伐克语", "斯洛文尼亚语", "立陶宛语", "拉脱维亚语", "爱沙尼亚语", "世界语"
)

enum class ModelCatalog(
    val title: String,
    val fileName: String,
    val repository: String,
    val sha256: String,
    val sizeBytes: Long,
    val targetLanguages: List<String>,
    val promptStyle: PromptStyle,
) {
    HY_MT3(
        title = "腾讯混元 Hy-MT3 · 1.8B",
        fileName = "Hy-MT3-1.8B-Q4_K_M.gguf",
        repository = "Tencent-Hunyuan/Hy-MT3-1.8B-GGUF",
        sha256 = "bae6e591103654ff43ef0de7d1492f6e6df1f955505f6bb2cc52e86fc399a942",
        sizeBytes = 1_348_432_160L,
        targetLanguages = commonLanguages + listOf(
            "藏语", "维吾尔语", "粤语", "蒙古语", "哈萨克语", "阿塞拜疆语", "乌兹别克语", "吉尔吉斯语", "塔吉克语", "普什图语",
            "库尔德语", "意第绪语", "亚美尼亚语", "格鲁吉亚语", "爪哇语", "巽他语", "宿务语", "马达加斯加语", "阿姆哈拉语", "索马里语",
            "海地克里奥尔语", "巴斯克语", "加泰罗尼亚语", "加利西亚语", "卢森堡语", "马耳他语", "梵语", "信德语", "阿萨姆语", "奥里亚语",
            "苏格兰盖尔语", "新挪威语", "传统蒙古语", "西里尔哈萨克语", "西里尔蒙古语", "鞑靼语", "巴什基尔语", "中库尔德语"
        ),
        promptStyle = PromptStyle.HY_MT3,
    ),
    INDEX_TRANSLATE(
        title = "Index Translate · 2B",
        fileName = "Index-Translate-2B.Q4_K_M.gguf",
        repository = "IndexTeam/Index-Translate-2B-GGUF",
        sha256 = "044b313d29342bd3b2c77cbb64023ca0d209bd9b3247763f9d162767ef2d746a",
        sizeBytes = 1_312_164_352L,
        targetLanguages = commonLanguages + listOf(
            "藏语", "维吾尔语", "粤语", "蒙古语", "哈萨克语", "阿塞拜疆语", "乌兹别克语", "吉尔吉斯语", "塔吉克语", "普什图语",
            "库尔德语", "意第绪语", "亚美尼亚语", "格鲁吉亚语", "爪哇语", "巽他语", "宿务语", "马达加斯加语", "阿姆哈拉语", "索马里语",
            "海地克里奥尔语", "巴斯克语", "加泰罗尼亚语", "加利西亚语", "卢森堡语", "马耳他语", "梵语", "信德语", "阿萨姆语", "奥里亚语",
            "苏格兰盖尔语", "新挪威语", "传统蒙古语", "西里尔哈萨克语", "西里尔蒙古语", "鞑靼语", "巴什基尔语", "中库尔德语",
            "南非荷兰语", "毛利语", "卢旺达语", "约鲁巴语", "伊博语", "豪萨语", "祖鲁语", "科萨语", "卢干达语", "林加拉语",
            "齐切瓦语", "奥罗莫语", "提格利尼亚语", "法罗语", "布列塔尼语", "科西嘉语", "撒丁语", "西西里语", "弗留利语",
            "北萨米语", "格陵兰语", "萨摩亚语", "汤加语", "斐济语", "夏威夷语", "巴厘语", "马都拉语", "伊洛卡诺语", "希利盖农语"
        ),
        promptStyle = PromptStyle.INDEX,
    ),
}

enum class PromptStyle { HY_MT3, INDEX }
