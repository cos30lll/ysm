"""桌面和 Android 共用的工具链约定、固定上游版本与 javac 调用。"""
from pathlib import Path
import subprocess

creatorDirectory = Path(__file__).resolve().parents[1]
javaRevision = "3ec7068136f9a6a07d0eb227d69b20b8bcc00d85"
nativeRevision = "e284742844c1e3b3fe82594c7f39990c62a5d89e"


def run(*arguments, cwd=None, env=None):
    subprocess.run([str(argument) for argument in arguments], cwd=cwd, env=env, check=True)


def verifyRevision(directory, expected):
    actual = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=directory, text=True).strip()
    if actual != expected:
        raise ValueError(f"{directory}: expected {expected}, found {actual}")


def applyPatch(source, patch):
    """持久构建缓存可能已打补丁。反向检查成功即可复用，其他情况由 git apply 给出差异诊断。"""
    command = ["git", "apply", "--ignore-space-change"]
    applied = subprocess.run([*command, "--reverse", "--check", patch], cwd=source, capture_output=True)
    if applied.returncode:
        run(*command, patch, cwd=source)


def compileJava(scratch, arguments):
    # 依赖路径可能超过 Windows 命令行长度限制。每个参数独占一行并加引号，保留路径中的空格。
    argFile = scratch / "javac.args"
    quoted = ['"' + str(argument).replace("\\", "/") + '"' for argument in arguments]
    argFile.write_text("\n".join(quoted), encoding="utf-8")
    run("javac", "-J-Dfile.encoding=UTF-8", "@" + str(argFile))
