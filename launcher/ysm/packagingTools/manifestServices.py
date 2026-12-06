"""为手机游戏进程写入 Firebase 所需的私有服务组件。"""

discoveryService = "com.google.firebase.components.ComponentDiscoveryService"
transportService = "com.google.android.datatransport.runtime.backends.TransportBackendDiscovery"
messageService = "com.mojang.minecraftpe.NotificationListenerService"
messageAction = "com.google.firebase.MESSAGING_EVENT"
registrars = [
    "com.google.firebase.messaging.FirebaseMessagingRegistrar",
    "com.google.firebase.datatransport.TransportRegistrar",
    "com.google.firebase.installations.FirebaseInstallationsRegistrar",
]
registrarValue = "com.google.firebase.components.ComponentRegistrar"
transportBackend = "backend:com.google.android.datatransport.cct.CctBackendFactory"
playVersion = "com.google.android.gms.version"


def addStrings(strings):
    for value in [
        discoveryService,
        transportService,
        messageService,
        messageAction,
        registrarValue,
        transportBackend,
        playVersion,
        "cct",
        *("com.google.firebase.components:" + r for r in registrars),
    ]:
        if value not in strings:
            strings.append(value)


def services(element, strings, line):
    def string(name, value):
        return name, 0x03, strings.index(value)

    def metadata(name, value):
        return element(strings, line, "meta-data", [string("name", name), string("value", value)])

    def service(name, children):
        return element(
            strings,
            line,
            "service",
            [string("name", name), ("exported", 0x12, 0), string("process", ":game")],
            children,
        )

    registrarNodes = b"".join(
        metadata("com.google.firebase.components:" + r, registrarValue) for r in registrars
    )
    action = element(strings, line, "action", [string("name", messageAction)])
    # 与游戏依赖的 Play Services 资源版本对齐。
    version = element(strings, line, "meta-data", [string("name", playVersion), ("value", 0x10, 12451000)])
    return (
        version
        + service(discoveryService, registrarNodes)
        + service(transportService, metadata(transportBackend, "cct"))
        + service(messageService, element(strings, line, "intent-filter", [], action))
    )
