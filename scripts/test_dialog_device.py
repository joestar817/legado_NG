"""实机验收规则的负例。仅用临时文件测试检查器，不提供实机通过证据。"""
import hashlib
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import Mock, patch

from check_dialog_device import SETTINGS, decode, validate


class DeviceEvidenceTest(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        root = Path(temp.name)
        self.report = root / "report.json"
        self.apk = root / "test.apk"
        self.apk.write_bytes(b"tested build")
        self.dimensions = {}
        self.probe = lambda path: self.dimensions[path.name]
        settings = dict.fromkeys(SETTINGS, "original")
        self.runs = {}
        self.data = dict(serial="test", before=settings, after=settings.copy(),
                         cases=["form"], imeCases=["form"], runs=self.runs)
        for mode, w, h in [("long", 372, 827), ("short", 372, 640),
                           ("land", 827, 372), ("large", 372, 827)]:
            video = mode + ".mp4"
            trace = mode + ".csv"
            (root / video).write_bytes(mode.encode())
            (root / trace).write_text("frame,pts,status\n0,0,system\n1,0.13,stable\n", encoding="utf-8")
            self.dimensions[video] = (w * 3, h * 3, [0, 0.13])
            clip = dict(video=video, frames=trace, encodedFrames=2, reviewed=True,
                        imeHeightPx=470, imeRestored=True)
            self.runs[mode] = dict(widthDp=w, heightDp=h, widthPx=w * 3, heightPx=h * 3,
                                   fontScale=1.3 if mode == "large" else 1, rotation=int(w > h),
                                   apkSha256=hashlib.sha256(self.apk.read_bytes()).hexdigest(),
                                   clips={"form": clip})

    def check(self, short_portrait=False):
        self.report.write_text(json.dumps(self.data), encoding="utf-8")
        return validate(self.report, self.apk, self.probe, short_portrait)

    def test_complete(self):
        self.assertEqual(self.check(), (1, 4, 8))

    def test_short_portrait_scope_has_to_be_explicit_and_excludes_tall_screens(self):
        self.data["runs"] = {"short": self.runs["short"]}
        self.assertRaises(ValueError, self.check)
        self.assertEqual(self.check(short_portrait=True), (1, 1, 2))
        self.data["runs"]["short"] = self.runs["long"]
        self.assertRaises(ValueError, self.check, True)

    @patch("check_dialog_device.subprocess.run")
    def test_codec_tag_is_not_a_resolution(self, run):
        run.return_value = Mock(returncode=0, stdout="frame=1\nframe=2\nprogress=end\n",
                                stderr="Video: h264 (avc1 / 0x31637661), yuv420p, 2480x1116\n"
                                       "n: 0 pts: 0 pts_time:0\nn: 1 pts: 120 pts_time:0.12")
        self.assertEqual(decode(Path("capture.mp4"), "ffmpeg"), (2480, 1116, [0, 0.12]))

    def test_missing_profile_or_dialog(self):
        profile = self.runs.pop("land")
        self.assertRaises(ValueError, self.check)
        self.runs["land"] = profile
        self.data["cases"].append("another dialog")
        self.assertRaises(ValueError, self.check)

    def test_fake_profile_stale_package_or_unrestored_settings(self):
        for target, key, bad in [(self.runs["short"], "heightPx", 2481),
                                 (self.runs["land"], "rotation", 0),
                                 (self.runs["large"], "fontScale", 1.0),
                                 (self.runs["long"], "apkSha256", "old"),
                                 (self.data["after"], "ime", "test keyboard")]:
            with self.subTest(key=key), patch.dict(target, {key: bad}):
                self.assertRaises(ValueError, self.check)

    def test_missing_or_incomplete_recording(self):
        clip = self.runs["short"]["clips"]["form"]
        for key, bad in [("encodedFrames", 4), ("imeHeightPx", 0), ("imeRestored", False),
                         ("reviewed", False), ("video", "long.mp4"), ("frames", "missing.csv")]:
            with self.subTest(key=key), patch.dict(clip, {key: bad}):
                self.assertRaises(ValueError, self.check)
        for bad in ([0], [0, 0.04]):
            self.dimensions["long.mp4"] = (1116, 2481, bad)
            self.assertRaises(ValueError, self.check)

    def test_same_video_renamed_for_large_text_is_not_a_second_recording(self):
        root = self.report.parent
        (root / "large.mp4").write_bytes((root / "long.mp4").read_bytes())
        self.assertRaises(ValueError, self.check)

    def test_unresolved_frame_and_gap(self):
        for bad in ("1,0.2,unknown", "2,0.2,stable", "1,-1,stable"):
            (self.report.parent / "long.csv").write_text(
                "frame,pts,status\n0,0,stable\n" + bad, encoding="utf-8")
            self.assertRaises(ValueError, self.check)


if __name__ == "__main__":
    unittest.main()
