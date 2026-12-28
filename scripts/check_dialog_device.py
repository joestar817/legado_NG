"""本地核对弹窗实机录屏、逐帧记录及恢复结果。证据保留在本地，CI 只测试校验规则。"""
import argparse
import csv
import hashlib
import json
import math
from pathlib import Path
import re
import shutil
import subprocess
import sys


REQUIRED = {"long", "short", "land", "large"}
SETTINGS = {"size", "density", "font_scale", "user_rotation_mode", "user_rotation",
            "accelerometer_rotation", "fixed_to_user_rotation", "ime", "enabled_input_methods",
            "show_ime_with_hard_keyboard", "foreground"}


def require(ok, message):
    if not ok:
        raise ValueError(message)


def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def decode(path, ffmpeg):
    # 使用原时间戳解码。screenrecord 是可变帧率，不能用时长乘刷新率估算。
    result = subprocess.run(
        [ffmpeg, "-nostdin", "-hide_banner", "-nostats", "-xerror", "-threads", "1",
         "-filter_threads", "1", "-i", path.name, "-map", "0:v:0", "-an",
         "-vf", "showinfo=checksum=0", "-fps_mode", "passthrough",
         "-progress", "pipe:1", "-f", "null", "-"],
        cwd=path.parent, capture_output=True, text=True, encoding="utf-8", errors="replace",
    )
    dimensions = re.search(r"Video:[^\n]*?\b([1-9]\d+)x([1-9]\d+)\b", result.stderr)
    frames = re.findall(r"^frame=\s*(\d+)", result.stdout, re.MULTILINE)
    require(result.returncode == 0 and dimensions and frames and "progress=end" in result.stdout,
            f"{path} 解码失败。{result.stderr[-250:]}")
    pts = [float(t) for t in re.findall(r"\bn:\s*\d+\s+pts:\s*-?\d+\s+pts_time:\s*([0-9.e+-]+)", result.stderr)]
    require(len(pts) == int(frames[-1]), f"{path} 缺少原始帧时间")
    return int(dimensions[1]), int(dimensions[2]), pts


def frame_times(trace):
    times = []
    visible = False
    with trace.open(encoding="utf-8-sig", newline="") as stream:
        for row in csv.DictReader(stream):
            pts = float(row["pts"])
            require(int(row["frame"]) == len(times) and math.isfinite(pts) and pts >= 0
                    and (not times or pts >= times[-1]), f"{trace} 第 {len(times)} 帧的序号或时间异常")
            require(row["status"] in {"stable", "action", "system", "background"},
                    f"{trace} 第 {len(times)} 帧尚未判定")
            visible |= row["status"] == "stable"
            times.append(pts)
    require(visible and len(times) > 1 and times[-1] > times[0], f"{trace} 缺少稳定画面或只有单帧")
    return times


def check_profiles(runs, short_portrait):
    if short_portrait:
        require("short" in runs, "缺少短竖屏录屏")
        for name, run in runs.items():
            require(0 < run["widthDp"] < run["heightDp"] <= 640
                    and 0 < run["widthPx"] < run["heightPx"] and run["rotation"] in (0, 2),
                    f"{name} 不是短竖屏配置")
        if "shortlarge" in runs:
            require(runs["shortlarge"]["fontScale"] >= 1.3, "短屏大字号未生效")
        return
    require(REQUIRED <= runs.keys(), "缺少长屏、短屏、横屏或大字号")
    long, short, land, large = (runs[k] for k in ("long", "short", "land", "large"))
    require(long["widthDp"] == short["widthDp"] < short["heightDp"] < long["heightDp"]
            and long["widthPx"] == short["widthPx"] < short["heightPx"] < long["heightPx"],
            "长短屏必须同宽且高度不同")
    require(land["widthDp"] > land["heightDp"] and land["widthPx"] > land["heightPx"]
            and land["rotation"] in (1, 3), "缺少真实横屏")
    require(large["fontScale"] >= 1.3 and large["fontScale"] > long["fontScale"], "大字号未生效")
    require(all(run["fontScale"] == long["fontScale"] for run in (short, land)), "普通字号不一致")


def validate(report, apk, probe, short_portrait=False):
    data = json.loads(report.read_text(encoding="utf-8-sig"))
    require(data["serial"].strip(), "缺少设备序列号")
    before, after = data["before"], data["after"]
    require(SETTINGS <= before.keys() and all(before[k] not in (None, "") for k in SETTINGS),
            "原设置记录不完整")
    require(before == after, "未恢复原设置或前台页面")
    cases, ime_cases = set(data["cases"]), set(data["imeCases"])
    require(cases and len(cases) == len(data["cases"]) and ime_cases <= cases, "弹窗清单为空、重复或遗漏输入窗")
    runs = data["runs"]
    check_profiles(runs, short_portrait)
    digest = sha256(apk)
    used = set()
    recordings = {}
    total = 0
    for mode, run in runs.items():
        require(run["apkSha256"] == digest, f"{mode} 录屏使用了其他安装包")
        require(set(run["clips"]) == cases, f"{mode} 录屏与弹窗清单不一致")
        for name, clip in run["clips"].items():
            key = f"{mode}/{name}"
            require(clip["reviewed"] is True, f"{key} 尚未通过逐帧检查")
            if name in ime_cases:
                require(clip["imeHeightPx"] > 0 and clip["imeRestored"] is True,
                        f"{key} 未确认键盘实际占高或收起后恢复")
            video, trace = ((report.parent / clip[k]).resolve() for k in ("video", "frames"))
            for path in (video, trace):
                require(path not in used and path.is_file() and path.stat().st_size, f"{key} 证据缺失或重复 {path}")
                used.add(path)
            previous = recordings.setdefault(sha256(video), key)
            require(previous == key, f"{key} 与 {previous} 使用了同一段录屏")
            checked = frame_times(trace)
            require(clip["encodedFrames"] == len(checked), f"{key} 录制帧数与逐帧记录不一致")
            width, height, decoded = probe(video)
            require(len(checked) == len(decoded), f"{key} 解码帧数不一致")
            require(all(abs(a - b) <= 0.001 for a, b in zip(checked, decoded)), f"{key} 逐帧时间与录屏不一致")
            require((width, height) == (run["widthPx"], run["heightPx"]), f"{key} 视频分辨率不符")
            total += len(checked)
    return len(cases), len(runs), total


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("report", type=Path, help="本地实机验收 JSON")
    parser.add_argument("--apk", type=Path, required=True, help="待验收的最终安装包")
    parser.add_argument("--short-portrait", action="store_true", help="用户指定只验收短竖屏时使用，单独报告范围")
    parser.add_argument("--ffmpeg", default=shutil.which("ffmpeg") or shutil.which("ffmpeg.exe") or "ffmpeg")
    args = parser.parse_args()
    try:
        cases, runs, total = validate(args.report, args.apk, lambda path: decode(path, args.ffmpeg),
                                      args.short_portrait)
    except (KeyError, TypeError, OSError, ValueError, csv.Error) as exc:
        print(f"实机证据检查未通过，{exc}", file=sys.stderr)
        return 1
    scope = "仅短竖屏" if args.short_portrait else "常规四档"
    print(f"实机证据检查通过（{scope}）。{cases} 个场景，{runs} 档配置，{total} 帧。")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
