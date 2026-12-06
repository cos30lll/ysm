"""将作者查询映射到游戏变量。独立包按动画时间计算作者弹簧的目标值。"""

import re

from .. import bedrock119

ysmExpressions = {
    "ysm.is_close_eyes": "variable.is_blinking",
    "ysm.head_pitch": "query.target_x_rotation",
    "ysm.head_yaw": "query.target_y_rotation",
    "ysm.elytra_rot_z": "(query.is_gliding ? math.lerp(-15,-90,(query.position_delta(1) < 0 ? 1-math.pow(-query.movement_direction(1),1.5) : 1)) : (query.is_sneaking ? -45 : -15))",
}
parrotNames = ("empty", "red_blue", "blue", "green", "yellow_blue", "gray")
parrotVariant = r"ysm\.(?:left|right)_shoulder_parrot_variant\b(?:\s*\(\s*\))?"
parrotPresent = r"ysm\.has_(?:left|right)_shoulder_parrot\b(?:\s*\(\s*\))?"
quotedLiteral = r"'(?:\\.|[^'\\])*'" + "|" + r'"(?:\\.|[^"\\])*"'
playerItem = re.compile(
    rf"{quotedLiteral}|(?<![\w.])ysm\.((?:mainhand|offhand)_charged_crossbow|is_fishing)\b(?:\s*\(\s*\)|(?!\s*\())",
    re.I,
)
parrotAtom = rf"(?:{parrotVariant}|{quotedLiteral})"
parrotOperand = rf"(?:{parrotAtom}|\(\s*{parrotAtom}\s*\))"
parrotTerms = re.compile(
    rf"(?<![\w.])({parrotOperand})\s*(==|!=)\s*({parrotOperand})"
    rf"|({quotedLiteral})|(?<![\w.])({parrotPresent})|(?<![\w.])({parrotVariant})",
    re.I,
)


def lowerShoulderQueries(value):
    if "shoulder_parrot" not in value.lower():
        return value

    def field(token):
        return "variable.ysm_" + ("left" if "left_shoulder" in token.lower() else "right") + "_shoulder_colour"

    def ungroup(token):
        return token[1:-1].strip() if token.startswith("(") else token

    def operand(token):
        token = ungroup(token)
        if re.fullmatch(parrotVariant, token, re.I):
            return field(token)
        name = token[1:-1]
        return str(parrotNames.index(name) if name in parrotNames else -1)

    def replace(match):
        left, op, right, _, present, variant = match.groups()
        if present:
            return f"({field(present)} != 0)"
        if variant:
            raise ValueError("A shoulder parrot variant is a string; use == or != in a scalar expression")
        if left and any(re.fullmatch(parrotVariant, ungroup(t), re.I) for t in (left, right)):
            return f"({operand(left)} {op} {operand(right)})"
        return match.group()

    return parrotTerms.sub(replace, value)


def translateSprings(value):
    value = lowerShoulderQueries(value)
    if "_charged_crossbow" in value.lower() or "is_fishing" in value.lower():
        value = playerItem.sub(lambda m: f"variable.ysm_{m[1].lower()}" if m[1] else m[0], value)
    call = "ysm.second_order("
    while call in value:
        start = value.index(call)
        begin = start + len(call)
        depth, quote, args = 0, "", []
        for end in range(begin, len(value)):
            c = value[end]
            if quote:
                if c == quote:
                    quote = ""
            elif c in ("'", '"'):
                quote = c
            elif c == "(":
                depth += 1
            elif c == ")" and depth == 0:
                break
            elif c == ")":
                depth -= 1
            elif c == "," and depth == 0:
                args.append(value[begin:end].strip())
                begin = end + 1
        else:
            raise ValueError("Unclosed ysm.second_order")
        args.append(value[begin:end].strip())
        if len(args) != 5 or not re.fullmatch(r"""('[^']+'|"[^"]+")""", args[0]):
            raise ValueError("Expected a named five-argument ysm.second_order")
        # 原版资源包无法运行作者的弹簧求解器，在该表达式的时间作用域读取目标。
        value = value[:start] + f"({args[1]})" + value[end + 1 :]
    return value


def translateExpression(value):

    def replace(match):
        symbol = match.group(0)
        if symbol not in ysmExpressions:
            raise ValueError(f"Unsupported YSM expression {symbol}")
        return ysmExpressions[symbol]

    return re.sub(r"\bysm\.[a-zA-Z0-9_]+", replace, translateSprings(value))


def compileClip(name, raw, skipped):
    """局部通道的限制由版本适配器记录，缺少全局播放输入时跳过整个片段。"""
    try:
        return bedrock119.translateAnimation(name, raw, skipped, translateExpression)
    except ValueError as error:
        skipped.append(f"{name}: {error}")
        return None
