"""检查居中弹窗的高度动画。可独立扫描，也供本机 NG 暂存检查使用。"""
from pathlib import Path
import re
import subprocess
from typing import NamedTuple


ROOT = Path(__file__).resolve().parents[1]
WINDOWS = {"showReadComposeDialog", "NgActionDialogWindow", "NgPaneDialog", "Dialog", "AlertDialog"}
PANELS = {
    "NgDialog", "NgDialogFrame", "NgDialogPanel", "NgActionDialogContent", "NgActionDialogSurface",
    "NgDialogSurface", "NgEditorDialog", "NgInputDialogContent", "NgPaneDialogContent",
}
STABLE_CONTAINERS = {"NgStablePanelHost", "ModalBottomSheet", "Popup"}
MOTION = {
    "AnimatedVisibility", "AnimatedContent", "animateContentSize", "expandVertically",
    "shrinkVertically", "expandIn", "shrinkOut", "NgFormExpandableRow", "NgExpandableSettingsItem",
}
VIEWPORT = "rememberNgStableDialogViewport"
LIST_CHECKS = {"NgChoiceDialogList", "NgManagedListDialogContent", "setNgStablePanelContent", "applyNgStablePanelWindow",
               "ngStableDialogViewport"}
MESSAGE = "居中弹窗不能随展开动画逐帧变高。请直接按展开状态布局，并在稳定窗口内用 NgStablePanelHost 居中。"
LITERAL = re.compile(r'(?s:/\*.*?\*/|""".*?""")|//[^\n]*|"(?:\\.|[^"\\\n])*"|\'(?:\\.|[^\'\\\n])*\'')
CALL = re.compile(r"\b(\w+)\s*(?=[({])")
FUNCTION = re.compile(r"\bfun\s+(?:[\w.<>?]+\.)?(\w+)\s*\(")
BODY = re.compile(r"\s*(?::\s*[\w.<>?]+)?\s*([={])\s*")
TRAILING_LAMBDA = re.compile(r"\s*\{")
STABLE_READER = re.compile(r"\b(?:bottomAligned|fullScreen|stableCenter)\s*=\s*true\b")
LOADING_BRANCH = re.compile(
    r"(?:\bif\s*\(\s*(?:[\w.]*[Ll]oading|[\w.]+\s*==\s*null)\s*\)|\b[\w.]*[Ll]oading\s*->)"
    r"\s*(?:item\s*(?:\([^{}]*\))?\s*)?\{"
)
SPINNER = re.compile(r"\bCircularProgressIndicator\s*\(")
SAFE_TRANSITION = (
    r"(?:(?:fade|scale|slide){direction}(?:Horizontally|Vertically)?\s*\("
    r"|(?:Enter|Exit)Transition\.None\b|(?:expand|shrink)Horizontally\s*\()"
)


class Finding(NamedTuple):
    line: int
    touched: set[int]
    reason: str


def changes_height(name, args):
    if name == "AnimatedVisibility":
        # 只写 enter 或 exit 时，另一侧仍有默认的尺寸动画。
        return not all(re.search(r"\b" + side + r"\s*=\s*" + SAFE_TRANSITION.format(direction=direction), args)
                       for side, direction in (("enter", "In"), ("exit", "Out")))
    if name == "AnimatedContent":
        return not re.search(r"\busing\s*\(?\s*null\b", args)
    return name in MOTION


def violations(source):
    """检查尺寸回写，以及弹窗内容块和同文件具名函数里的高度动画。"""
    if VIEWPORT not in source and not any(name in source for name in MOTION | LIST_CHECKS):
        return
    code = LITERAL.sub(lambda m: re.sub(r"[^\n]", " ", m[0]), source)
    pairs, stack = {}, []
    for token in re.finditer(r"[(){}]", code):
        if token[0] in "({":
            stack.append(token.start())
        elif stack:
            pairs[stack.pop()] = token.end()

    def line(i):
        return code.count("\n", 0, i) + 1

    def call_end(start):
        end = pairs.get(start, start)
        if code[start] == "(":
            tail = TRAILING_LAMBDA.match(code, end)
            if tail:
                end = pairs.get(tail.end() - 1, end)
        return end

    def stable(call):
        return call[1] in STABLE_CONTAINERS or (
            call[1] == "showReadComposeDialog"
            and STABLE_READER.search(code[call.end():pairs.get(call.end(), call.end())])
        )

    # 只在同一个 Fragment 内检查窗口和面板的配对，避免误判文件内的其他窗口。
    for fragment in re.finditer(r"\bclass\s+\w+[^{}]*\{", code):
        if not re.search(r":\s*[\w.]*DialogFragment\s*\(", fragment[0]):
            continue
        start = fragment.end() - 1
        calls = {m[1]: line(m.start()) for m in CALL.finditer(code, start, pairs.get(start, start))}
        if "setNgStablePanelContent" in calls and "applyNgStablePanelWindow" not in calls:
            location = calls["setNgStablePanelContent"]
            yield Finding(location, {location, calls.get("applyNgDialogWindow", location)},
                          "setNgStablePanelContent 需要配套 applyNgStablePanelWindow，避免加载时移动整个窗口。")
        elif ("applyNgStablePanelWindow" in calls and "setNgStablePanelContent" not in calls
              and "NgStablePanelHost" not in calls and ("setContent" in calls or "setNgPanelContent" in calls)):
            location = calls["applyNgStablePanelWindow"]
            yield Finding(location, {location, calls.get("setNgPanelContent") or calls["setContent"]},
                          "全高窗口需要在稳定面板内居中内容，请配套使用 setNgStablePanelContent。")
        elif "NgManagedListDialogContent" in calls and "applyNgDialogWindow" in calls:
            location = calls["NgManagedListDialogContent"]
            yield Finding(location, {location, calls["applyNgDialogWindow"]},
                          "管理列表应在稳定窗口内切换空态与列表，请核对 setNgStablePanelContent。")

    for call in CALL.finditer(code):
        if call[1] not in {"NgChoiceDialogList", "NgActionDialogWindow", "ngStableDialogViewport"}:
            continue
        args_end = pairs.get(call.end(), call.end())
        args = code[call.end():args_end]
        end = call_end(call.end())
        body = code[args_end:end]
        if call[1] == "ngStableDialogViewport":
            # 布局回调会在 LazyColumn 测量后执行。直接订阅刚写入的值会使空列表持续重测。
            info = re.search(r"\bval\s+\w+\s*=\s*\w+\.layoutInfo\b", body)
            if info and "withoutReadObservation" not in body:
                location = line(args_end + info.start())
                yield Finding(location, {line(call.start()), location},
                              "首屏测量只应读取本轮 layoutInfo 快照，请用 Snapshot.withoutReadObservation。")
            continue
        # 只检查加载分支内的占位。行内进度或保存按钮的忙碌状态不决定列表高度。
        for branch in LOADING_BRANCH.finditer(code, args_end, end):
            spinner = SPINNER.search(code, branch.end(), pairs.get(branch.end() - 1, branch.end()))
            if spinner:
                break
        else:
            continue
        location = line(call.start())
        touched = set(range(location, line(args_end) + 1)) | {line(branch.start()), line(spinner.start())}
        if call[1] == "NgChoiceDialogList" and not re.search(r"\bitemsReady\s*=", args):
            yield Finding(location, touched, "列表中的加载占位不能决定首屏高度。请用 itemsReady 标记实际条目就绪。")
        if (call[1] == "NgActionDialogWindow" and "NgChoiceDialogList" in body
                and not re.search(r"\bstableCenter\s*=\s*true\b", args) and "NgStablePanelHost" not in body):
            yield Finding(location, touched, "加载后切换到选择列表时应用 stableCenter，避免按钮越过屏幕底边。")

    # 在组合期把首屏值传给 heightIn，测量时才回写，会让窗口先显示估算高度。
    for binding in re.finditer(r"\bval\s+(\w+)\s*=\s*rememberNgStableDialogViewport\s*\(", code):
        viewport = r"\b" + re.escape(binding[1]) + r"\s*\.\s*"
        height = re.search(r"\.height(?:In)?\s*\(\s*(?:max\s*=\s*)?" + viewport + r"resolve\s*\(", code)
        if not height:
            continue
        capture = re.search(viewport + r"capture\s*\(", code)
        if capture:
            yield Finding(line(height.start()), {line(binding.start()), line(height.start()), line(capture.start())},
                          "弹窗应在首次布局内确定完整行高度，请复用 Modifier.ngStableDialogViewport。")

    definitions, functions = set(), {}
    for decl in FUNCTION.finditer(code):
        definitions.add(decl.start(1))
        body = BODY.match(code, pairs.get(decl.end() - 1, decl.end()))
        if body and body[1] == "{":
            start = body.start(1)
            functions[decl[1]] = (start, pairs.get(start, start))
        elif body:
            expr = CALL.match(code, body.end())
            if expr:
                functions[decl[1]] = (expr.start(), call_end(expr.end()))

    def find_motion(start, end, seen):
        skip = start
        for call in CALL.finditer(code, start, end):
            name = call[1]
            if call.start() < skip or call.start() in definitions:
                continue
            args_end = pairs.get(call.end(), call.end())
            if stable(call):
                skip = call_end(call.end())
            elif name in MOTION:
                if changes_height(name, code[call.end():args_end]):
                    # 同一个 AnimatedVisibility 的 enter/exit 合并为一次报告。
                    skip = args_end
                    yield (line(call.start()), set(range(line(call.start()), line(args_end) + 1)))
            elif name in functions and name not in seen:
                seen.add(name)
                for motion, path in find_motion(*functions[name], seen):
                    yield motion, path | {line(call.start())}

    hosts, stable_end = [], 0
    for call in CALL.finditer(code):
        if call.start() in definitions:
            continue
        if stable(call):
            stable_end = max(stable_end, call_end(call.end()))
        # 稳定宿主内只跳过同一窗口的内容。它另开的子弹窗仍需单独检查。
        elif call[1] in WINDOWS or (call[1] in PANELS and call.start() >= stable_end):
            hosts.append((call.start(), call.end(), call_end(call.end())))
    # 手写 ComponentDialog + ComposeView 也可能使用默认的 WRAP_CONTENT。
    for start, end in functions.values():
        body = code[start:end]
        if "ComponentDialog(" in body and "ComposeView(" in body and "setContentView(" in body:
            if not re.search(r"\bheight\s*=\s*[\w.]*MATCH_PARENT|,\s*[\w.]*MATCH_PARENT\s*,?\s*\)", body):
                hosts.append((start + body.index("ComponentDialog("), start, end))
    reported = {}
    for host, start, end in hosts:
        for motion, path in find_motion(start, end, set()):
            _, touched = reported.setdefault(motion, (line(host), set()))
            touched.update(path | {line(host)})
    for motion, (host, touched) in reported.items():
        yield Finding(motion, touched, f"{MESSAGE}（窗口调用在第 {host} 行）")


def main():
    # Git 先筛选可能含动画的文件，避免在 Windows 工作树逐个打开所有 Kotlin 源码。
    result = subprocess.run(
        ["git", "grep", "--untracked", "-lz", "-E", "|".join(sorted(MOTION | LIST_CHECKS | {VIEWPORT})), "--",
         "app/src/main/**/*.kt", "app/src/debug/**/*.kt"],
        cwd=ROOT, stdout=subprocess.PIPE,
    )
    if result.returncode not in (0, 1):
        return result.returncode
    failed = False
    for path in result.stdout.decode("utf-8").split("\0"):
        if not path:
            continue
        for issue in violations((ROOT / path).read_text(encoding="utf-8")):
            print(f"{path}:{issue.line}  {issue.reason}")
            failed = True
    return int(failed)


if __name__ == "__main__":
    raise SystemExit(main())
