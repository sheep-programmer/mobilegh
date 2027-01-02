"""Refresh the bundled GitHub emoji catalog with gh. Run from the repository root."""

import json
from pathlib import Path
import re
import subprocess

GEMOJI = "fadaeaf1f1a9be82b321316a6c5502e43138b2f6"
CLDR_JSON = "47.0.0"
ASSETS = "https://github.githubassets.com/images/icons/emoji/"

CATEGORY_IDS = {
    "Smileys & Emotion": "smileys",
    "People & Body": "people",
    "Animals & Nature": "animals",
    "Food & Drink": "food",
    "Travel & Places": "travel",
    "Activities": "activities",
    "Objects": "objects",
    "Symbols": "symbols",
    "Flags": "flags",
}

CUSTOM_ZH = {
    "accessibility": ["无障碍", "辅助功能"],
    "atom": ["原子", "编辑器"],
    "basecamp": ["大本营", "协作"],
    "basecampy": ["大本营", "协作"],
    "bowtie": ["领结"],
    "copilot": ["副驾驶", "助手", "代码助手"],
    "dependabot": ["依赖机器人", "机器人", "自动更新"],
    "electron": ["电子", "跨平台"],
    "feelsgood": ["爽", "开心", "舒服"],
    "finnadie": ["快挂了", "撑不住"],
    "fishsticks": ["鱼条", "食物"],
    "goberserk": ["狂暴", "发狂", "怒"],
    "godmode": ["无敌", "上帝模式"],
    "hurtrealbad": ["重伤", "受伤", "痛"],
    "neckbeard": ["胡子", "宅男"],
    "octocat": ["章鱼猫", "吉祥物", "猫"],
    "rage1": ["暴怒", "生气", "发怒"],
    "rage2": ["暴怒", "生气", "发怒"],
    "rage3": ["暴怒", "生气", "发怒"],
    "rage4": ["暴怒", "生气", "发怒"],
    "shipit": ["松鼠", "发布", "上线", "发货"],
    "suspect": ["怀疑", "可疑", "盯"],
    "trollface": ["滑稽", "恶搞", "嘲讽"],
}

EXTRA_ZH_BY_ALIAS = {
    "+1": ["点赞", "赞", "顶", "棒", "好的", "牛", "支持"],
    "-1": ["踩", "反对", "不行"],
    "100": ["满分", "赞", "完美"],
    "angry": ["生气", "愤怒", "怒"],
    "bell": ["铃铛", "通知", "提醒"],
    "bookmark": ["书签", "收藏"],
    "books": ["书", "文档", "资料"],
    "broom": ["扫帚", "清理", "清除"],
    "bug": ["虫子", "缺陷", "报错", "漏洞"],
    "bulb": ["灯泡", "想法", "灵感", "提示"],
    "chart_with_upwards_trend": ["上升", "增长", "趋势", "统计"],
    "clap": ["鼓掌", "拍手", "赞", "厉害"],
    "clown_face": ["小丑"],
    "coffee": ["咖啡", "提神", "摸鱼"],
    "computer": ["电脑", "代码", "写代码", "开发"],
    "construction": ["施工", "开发中", "未完成"],
    "crescent_moon": ["月亮", "晚安"],
    "crossed_fingers": ["祝好运", "祈祷"],
    "crown": ["皇冠", "王者", "冠军"],
    "cry": ["哭", "流泪", "难过"],
    "dog": ["狗", "狗头"],
    "dotted_line_face": ["隐身", "透明", "消失"],
    "exploding_head": ["震惊", "炸裂", "裂开"],
    "eyes": ["看", "围观", "关注", "偷看"],
    "face_holding_back_tears": ["强忍泪水", "感动", "委屈"],
    "face_with_peeking_eye": ["偷看", "不敢看"],
    "facepalm": ["捂脸", "无语"],
    "fire": ["火", "热门", "火爆", "厉害", "牛"],
    "gear": ["齿轮", "设置", "配置"],
    "ghost": ["幽灵", "鬼"],
    "gift": ["礼物", "福利"],
    "grinning": ["笑", "开心", "微笑"],
    "hammer_and_wrench": ["工具", "修复", "重构"],
    "handshake": ["握手", "合作", "成交"],
    "hankey": ["便便", "大便", "屎"],
    "heart": ["爱心", "红心", "喜欢", "比心"],
    "heart_hands": ["比心", "爱心"],
    "hourglass_flowing_sand": ["沙漏", "等待", "加载中"],
    "joy": ["笑哭", "哈哈", "大笑"],
    "label": ["标签"],
    "link": ["链接"],
    "lock": ["锁", "安全", "私有", "加密"],
    "mag": ["放大镜", "搜索", "查找"],
    "melting_face": ["融化", "社死", "尴尬"],
    "memo": ["笔记", "文档", "记录"],
    "moneybag": ["钱", "发财", "赞助"],
    "muscle": ["加油", "力量", "强壮"],
    "nerd_face": ["眼镜", "学霸", "极客"],
    "ok_hand": ["好的", "没问题", "可以"],
    "package": ["包裹", "依赖", "打包", "发包"],
    "partying_face": ["派对", "庆祝", "开心"],
    "pleading_face": ["恳求", "求求了", "可怜", "委屈"],
    "pray": ["感谢", "谢谢", "拜托", "祈祷"],
    "pushpin": ["图钉", "置顶", "固定"],
    "rage": ["生气", "愤怒", "怒"],
    "rainbow": ["彩虹"],
    "raised_hands": ["举手", "欢呼", "耶", "太棒了"],
    "recycle": ["回收", "重构", "循环"],
    "robot": ["机器人", "自动化"],
    "rocket": ["火箭", "发布", "上线", "起飞"],
    "rofl": ["笑死", "哈哈", "滚地笑"],
    "rose": ["玫瑰", "送花"],
    "saluting_face": ["敬礼", "收到", "遵命"],
    "shaking_face": ["震惊", "抖动", "晕"],
    "shield": ["盾牌", "安全", "防护"],
    "shrug": ["摊手", "无奈"],
    "skull": ["骷髅", "无语", "笑死"],
    "smile": ["笑", "开心", "微笑"],
    "smiley": ["笑", "开心", "笑脸"],
    "smiling_face_with_tear": ["含泪微笑", "破防", "感动"],
    "sob": ["大哭", "哭", "呜呜", "泪奔"],
    "sparkles": ["闪亮", "新功能", "特效", "星星"],
    "star": ["星星", "收藏", "点赞"],
    "stopwatch": ["秒表", "耗时", "性能"],
    "sun_with_face": ["太阳", "早安"],
    "sunglasses": ["墨镜", "酷", "帅"],
    "sweat_smile": ["汗", "尴尬", "苦笑"],
    "tada": ["庆祝", "撒花", "礼花", "恭喜", "派对"],
    "test_tube": ["试管", "测试"],
    "thinking": ["思考", "想想", "疑惑"],
    "trophy": ["奖杯", "冠军", "第一"],
    "unlock": ["解锁", "公开"],
    "v": ["剪刀手", "胜利", "耶"],
    "warning": ["警告", "注意", "小心"],
    "watermelon": ["西瓜", "吃瓜"],
    "wave": ["挥手", "你好", "再见", "打招呼"],
    "white_check_mark": ["对勾", "完成", "通过", "正确", "已解决"],
    "wrench": ["扳手", "修复", "工具", "配置"],
    "x": ["叉", "错误", "失败", "关闭", "取消"],
    "zap": ["闪电", "性能", "提速", "快"],
    "zipper_mouth_face": ["闭嘴", "保密"],
}


def fetch(path):
    return subprocess.check_output(
        ["gh", "api", "-H", "Accept: application/vnd.github.raw+json", path], text=True
    )


def load_cldr_zh():
    paths = [
        f"repos/unicode-org/cldr-json/contents/cldr-json/cldr-annotations-derived-full/annotationsDerived/zh/annotations.json?ref={CLDR_JSON}",
        f"repos/unicode-org/cldr-json/contents/cldr-json/cldr-annotations-full/annotations/zh/annotations.json?ref={CLDR_JSON}",
    ]
    cldr = {}
    for path in paths:
        obj = json.loads(fetch(path))
        ann = obj.get("annotations", obj.get("annotationsDerived", {})).get("annotations", {})
        for glyph, entry in ann.items():
            words = []
            for word in entry.get("tts", []) + entry.get("default", []):
                cleaned = word.strip().replace("\t", " ").replace(",", " ")
                if cleaned and cleaned not in words:
                    words.append(cleaned)
            cldr[glyph] = words
            stripped = glyph.replace("\ufe0f", "")
            if stripped not in cldr:
                cldr[stripped] = words
    return cldr


def clean_keywords(names, zh_words, tags):
    out = []
    seen = set()
    alias_set = set(names)
    for word in zh_words:
        cleaned = word.strip().replace("\t", " ").replace(",", " ")
        if cleaned and cleaned not in seen:
            seen.add(cleaned)
            out.append(cleaned)
    for tag in tags:
        cleaned = tag.strip().lower().replace("\t", " ").replace(",", " ")
        if cleaned and cleaned not in alias_set and cleaned not in seen:
            seen.add(cleaned)
            out.append(cleaned)
    return ",".join(out)


def catalog(records, github, cldr_zh):
    rows = []
    seen = set()
    for item in records:
        names = item["aliases"]
        for name in names:
            if name in seen or not github.get(name, "").startswith(ASSETS + "unicode/"):
                raise ValueError(f"Unexpected Unicode alias {name}")
            seen.add(name)
        category = CATEGORY_IDS.get(item.get("category", ""))
        if not category:
            raise ValueError(f"Unexpected emoji category {item.get('category')}")
        glyph = item["emoji"]
        codes = "-".join(f"{ord(c):x}" for c in glyph)
        zh = list(cldr_zh.get(glyph) or cldr_zh.get(glyph.replace("\ufe0f", "")) or [])
        for name in names:
            zh.extend(EXTRA_ZH_BY_ALIAS.get(name, ()))
        keywords = clean_keywords(names, zh, item.get("tags", ()))
        rows.append(f"{','.join(names)}\t{codes}\t{category}\t{keywords}")
    for name in sorted(github.keys() - seen):
        if github[name] != f"{ASSETS}{name}.png?v8":
            raise ValueError(f"Check new GitHub emoji {name} and the pinned gemoji revision")
        keywords = clean_keywords([name], CUSTOM_ZH.get(name, ()), ())
        rows.append(f"{name}\tpng\tgithub\t{keywords}")
    if not all(re.fullmatch(r"[a-z0-9_+-]{1,64}", name) for name in github):
        raise ValueError("Unexpected emoji name")
    return "\n".join(rows) + "\n"


if __name__ == "__main__":
    base = "repos/github/gemoji/contents/"
    data = json.loads(fetch(f"{base}db/emoji.json?ref={GEMOJI}"))
    cldr_zh = load_cldr_zh()
    table = catalog(data, json.loads(fetch("emojis")), cldr_zh)
    license_text = fetch(f"{base}LICENSE?ref={GEMOJI}")
    cldr_license = fetch(f"repos/unicode-org/cldr-json/contents/LICENSE?ref={CLDR_JSON}")
    main = Path("app/src/main")
    (main / "resources").mkdir(exist_ok=True)
    (main / "resources/github-emojis.tsv").write_text(table, encoding="utf-8")
    (main / "assets/licenses/gemoji-MIT.txt").write_text(license_text, encoding="utf-8")
    (main / "assets/licenses/cldr-unicode.txt").write_text(cldr_license, encoding="utf-8")
