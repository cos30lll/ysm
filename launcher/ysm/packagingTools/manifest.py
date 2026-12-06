"""修改已编译的 Android 清单，保留 BlackBox 服务声明和原资源表索引。"""

from struct import pack, pack_into, unpack_from

from . import manifestServices

basePackage = "top.niunaijun.blackboxa64"
launcherPackage = "org.ysm.launcher"
welcomeActivity = "top.niunaijun.blackboxa.view.main.WelcomeActivity"
launcherActivity = launcherPackage + ".LauncherActivity"


def element(strings, line, tagName, attributes, children=b""):
    # Android 二进制 XML 的开始和结束节点都紧接着固定长度的扩展头。
    none = 0xFFFFFFFF
    android = strings.index("http://schemas.android.com/apk/res/android")
    tag = strings.index(tagName)
    encoded = b"".join(
        pack("<IIIHBBI", android, strings.index(name), value if kind == 0x03 else none, 8, 0, kind, value)
        for name, kind, value in attributes
    )
    start = pack("<HHIII", 0x0102, 16, 36 + len(encoded), line, none)
    start += pack("<II6H", none, tag, 20, 20, len(attributes), 0, 0, 0) + encoded
    end = pack("<HHIIIII", 0x0103, 16, 24, line, none, none, tag)
    return start + children + end


def documentActivity(strings, line):
    return element(
        strings,
        line,
        "activity",
        [
            ("theme", 0x01, 0x01030010),
            ("name", 0x03, strings.index("org.ysm.bedrock.SystemDocumentActivity")),
            ("exported", 0x12, 0),
            ("excludeFromRecents", 0x12, 0xFFFFFFFF),
            ("configChanges", 0x11, 0x04A0),
        ],
    )


def phoneActivity(strings, line):
    library = element(
        strings,
        line,
        "meta-data",
        [
            ("name", 0x03, strings.index("android.app.lib_name")),
            ("value", 0x03, strings.index("minecraftpe")),
        ],
    )
    return element(
        strings,
        line,
        "activity",
        [
            ("theme", 0x01, 0x01030007),
            ("name", 0x03, strings.index(launcherPackage + ".PhoneGameActivity")),
            ("exported", 0x12, 0),
            ("process", 0x03, strings.index(":game")),
            ("launchMode", 0x10, 2),
            ("screenOrientation", 0x10, 6),
            ("configChanges", 0x11, 0x40000FFF),
        ],
        library,
    )


def setString(section, pos, index):
    section[pos + 15] = 0x03
    pack_into("<I", section, pos + 8, index)
    pack_into("<I", section, pos + 16, index)


def manifest(raw, gameVersion, unified):
    offset = 8
    sections = []
    while offset < len(raw):
        kind, header, size = unpack_from("<HHI", raw, offset)
        assert size >= header and offset + size <= len(raw)
        sections.append((kind, bytearray(raw[offset : offset + size])))
        offset += size
    assert sections[0][0] == 1
    pool = sections[0][1]
    count, styles, flags, start, _ = unpack_from("<5I", pool, 8)
    assert not styles and not flags & 0x100, "Pinned manifest uses an unstyled UTF-16 string pool"
    strings = []
    for i in range(count):
        at = start + unpack_from("<I", pool, 28 + 4 * i)[0]
        length = unpack_from("<H", pool, at)[0]
        assert length < 32768
        strings.append(pool[at + 2 : at + 2 + 2 * length].decode("utf-16-le"))
    edited = [s.replace(basePackage, launcherPackage) for s in strings]
    edited[strings.index(welcomeActivity)] = launcherActivity
    label = len(edited)
    edited.append("ysm启动器")
    if unified:
        edited.extend(
            (
                gameVersion,
                launcherPackage + ".YsmApplication",
                "org.ysm.bedrock.SystemDocumentActivity",
                launcherPackage + ".PhoneGameActivity",
                launcherPackage + ".PhoneComponentFactory",
                ":game",
                "android.app.lib_name",
                "minecraftpe",
                "screenOrientation",
            )
        )
        manifestServices.addStrings(edited)
    result = []
    depth = 0
    replacedLabel = replacedTheme = False
    for kind, section in sections[1:]:
        if unified and kind == 0x0180:
            # Android 通过资源 ID 表解析框架属性。补上屏幕方向后，索引仍需与字符串池一致。
            index = edited.index("screenOrientation")
            section.extend(bytes((index + 1) * 4 + 8 - len(section)))
            pack_into("<I", section, 4, len(section))
            pack_into("<I", section, 8 + 4 * index, 0x0101001E)
        if kind == 0x0102:
            name = strings[unpack_from("<I", section, 20)[0]]
            offset, stride, attrs = unpack_from("<HHH", section, 24)
            attributes = {}
            for i in range(attrs):
                pos = 16 + offset + i * stride
                idx = unpack_from("<I", section, pos + 4)[0]
                attributes[strings[idx]] = pos
            isWelcome = (
                name == "activity"
                and "name" in attributes
                and strings[unpack_from("<I", section, attributes["name"] + 16)[0]] == welcomeActivity
            )
            if depth or (
                name == "activity"
                and "name" in attributes
                and strings[unpack_from("<I", section, attributes["name"] + 16)[0]].startswith(
                    "top.niunaijun.blackboxa.view."
                )
                and not isWelcome
            ):
                depth += 1
                continue
            if name == "application":
                setString(section, attributes["label"], label)
                if unified:
                    setString(section, attributes["name"], edited.index(launcherPackage + ".YsmApplication"))
                    setString(
                        section,
                        attributes["appComponentFactory"],
                        edited.index(launcherPackage + ".PhoneComponentFactory"),
                    )
                replacedLabel = True
            if unified and name == "manifest":
                pack_into("<I", section, attributes["versionCode"] + 16, 20)
                setString(section, attributes["versionName"], edited.index(gameVersion))
            if unified and name == "uses-sdk":
                pack_into("<I", section, attributes["minSdkVersion"] + 16, 26)
            if isWelcome:
                # EGL 表面创建前，先显示不透明的黑色窗口，避免屏幕短暂透出桌面。
                pos = attributes["theme"]
                assert section[pos + 15] == 1
                pack_into("<I", section, pos + 16, 0x01030007)  # Theme.Black.NoTitleBar.Fullscreen
                replacedTheme = True
        elif kind == 0x0103 and depth:
            depth -= 1
            continue
        elif unified and kind == 0x0103 and strings[unpack_from("<I", section, 20)[0]] == "application":
            result.append(documentActivity(edited, unpack_from("<I", section, 8)[0]))
            result.append(phoneActivity(edited, unpack_from("<I", section, 8)[0]))
            result.append(manifestServices.services(element, edited, unpack_from("<I", section, 8)[0]))
        if not depth:
            result.append(section)
    assert replacedLabel and replacedTheme and not depth
    offsets, data = [], bytearray()
    for text in edited:
        s = text.encode("utf-16-le")
        offsets.append(len(data))
        data.extend(pack("<H", len(s) // 2) + s + bytes(2))
    data.extend(bytes(-len(data) % 4))
    header = 28 + 4 * len(offsets)
    sp = pack("<HH6I", 1, 28, header + len(data), len(offsets), 0, 0, header, 0)
    content = sp + pack("<" + "I" * len(offsets), *offsets) + data + b"".join(result)
    return pack("<HHI", 3, 8, len(content) + 8) + content
